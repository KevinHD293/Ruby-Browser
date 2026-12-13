//! Minimal blocking WebSocket client (RFC 6455, client side) over rustls, enough for the
//! Edge Read Aloud protocol: text + binary messages, ping/pong, close. No extensions.

use std::io::{ErrorKind, Read, Write};
use std::net::{TcpStream, ToSocketAddrs};
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::{Duration, Instant};

use rustls::pki_types::ServerName;
use rustls::{ClientConnection, StreamOwned};

use super::gec::{base64, random_bytes};
use super::EdgeError;
use crate::dns_vpn::doh::SHARED_TLS_CONFIG;

const MAX_MESSAGE: usize = 8 * 1024 * 1024;
const POLL: Duration = Duration::from_millis(250);

pub enum Message {
    Text(String),
    Binary(Vec<u8>),
}

pub struct WebSocket {
    stream: StreamOwned<ClientConnection, TcpStream>,
    buf: Vec<u8>,
}

fn io_err(e: std::io::Error) -> EdgeError {
    EdgeError::Network(e.to_string())
}

impl WebSocket {
    pub fn connect(
        host: &str,
        path_and_query: &str,
        headers: &[(&str, String)],
        cancel: &AtomicBool,
        timeout: Duration,
    ) -> Result<WebSocket, EdgeError> {
        let addr = (host, 443u16)
            .to_socket_addrs()
            .map_err(|e| EdgeError::Network(format!("dns: {e}")))?
            .next()
            .ok_or_else(|| EdgeError::Network("dns: no address".into()))?;
        let tcp = TcpStream::connect_timeout(&addr, timeout).map_err(io_err)?;
        let _ = tcp.set_nodelay(true);
        let _ = tcp.set_read_timeout(Some(POLL));
        let _ = tcp.set_write_timeout(Some(Duration::from_secs(10)));
        let sni = ServerName::try_from(host.to_string()).map_err(|e| EdgeError::Network(e.to_string()))?;
        let conn = ClientConnection::new(SHARED_TLS_CONFIG.clone(), sni).map_err(|e| EdgeError::Network(e.to_string()))?;
        let mut ws = WebSocket { stream: StreamOwned::new(conn, tcp), buf: Vec::with_capacity(16 * 1024) };

        let key = base64(&random_bytes::<16>());
        let mut req = format!(
            "GET {path_and_query} HTTP/1.1\r\nHost: {host}\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: {key}\r\n"
        );
        for (k, v) in headers {
            req.push_str(k);
            req.push_str(": ");
            req.push_str(v);
            req.push_str("\r\n");
        }
        req.push_str("\r\n");
        ws.stream.write_all(req.as_bytes()).map_err(io_err)?;
        ws.stream.flush().map_err(io_err)?;

        // Read the HTTP response head.
        let deadline = Instant::now() + timeout;
        let head_end = loop {
            if let Some(p) = find(&ws.buf, b"\r\n\r\n") {
                break p + 4;
            }
            if ws.buf.len() > 16 * 1024 {
                return Err(EdgeError::Protocol("handshake response too large".into()));
            }
            ws.fill(deadline, cancel)?;
        };
        let head = String::from_utf8_lossy(&ws.buf[..head_end]).to_string();
        ws.buf.drain(..head_end);
        let status: u16 = head
            .lines()
            .next()
            .and_then(|l| l.split_whitespace().nth(1))
            .and_then(|s| s.parse().ok())
            .unwrap_or(0);
        if status != 101 {
            return Err(EdgeError::Rejected(status));
        }
        Ok(ws)
    }

    /// Reads more bytes into the buffer; polls `cancel` and the deadline between reads.
    fn fill(&mut self, deadline: Instant, cancel: &AtomicBool) -> Result<(), EdgeError> {
        let mut tmp = [0u8; 16 * 1024];
        loop {
            if cancel.load(Ordering::Relaxed) {
                return Err(EdgeError::Cancelled);
            }
            if Instant::now() >= deadline {
                return Err(EdgeError::Timeout);
            }
            match self.stream.read(&mut tmp) {
                Ok(0) => return Err(EdgeError::Network("connection closed".into())),
                Ok(n) => {
                    self.buf.extend_from_slice(&tmp[..n]);
                    return Ok(());
                }
                Err(e) if matches!(e.kind(), ErrorKind::WouldBlock | ErrorKind::TimedOut | ErrorKind::Interrupted) => continue,
                Err(e) => return Err(io_err(e)),
            }
        }
    }

    fn write_frame(&mut self, opcode: u8, payload: &[u8]) -> Result<(), EdgeError> {
        let mut frame = Vec::with_capacity(payload.len() + 14);
        frame.push(0x80 | opcode);
        let len = payload.len();
        if len < 126 {
            frame.push(0x80 | len as u8);
        } else if len <= u16::MAX as usize {
            frame.push(0x80 | 126);
            frame.extend_from_slice(&(len as u16).to_be_bytes());
        } else {
            frame.push(0x80 | 127);
            frame.extend_from_slice(&(len as u64).to_be_bytes());
        }
        let mask = random_bytes::<4>();
        frame.extend_from_slice(&mask);
        frame.extend(payload.iter().enumerate().map(|(i, b)| b ^ mask[i % 4]));
        self.stream.write_all(&frame).map_err(io_err)?;
        self.stream.flush().map_err(io_err)
    }

    pub fn send_text(&mut self, text: &str) -> Result<(), EdgeError> {
        self.write_frame(0x1, text.as_bytes())
    }

    /// Next complete message. Answers pings; a close frame or EOF is a network error.
    pub fn recv(&mut self, deadline: Instant, cancel: &AtomicBool) -> Result<Message, EdgeError> {
        let mut assembled: Vec<u8> = Vec::new();
        let mut assembled_op = 0u8;
        loop {
            let Some((fin, opcode, payload, used)) = self.parse_frame()? else {
                self.fill(deadline, cancel)?;
                continue;
            };
            self.buf.drain(..used);
            match opcode {
                0x9 => {
                    self.write_frame(0xA, &payload)?;
                }
                0xA => {}
                0x8 => {
                    let code = if payload.len() >= 2 { u16::from_be_bytes([payload[0], payload[1]]) } else { 0 };
                    return Err(EdgeError::Network(format!("closed by server ({code})")));
                }
                0x0 | 0x1 | 0x2 => {
                    if opcode != 0 {
                        assembled_op = opcode;
                        assembled.clear();
                    }
                    assembled.extend_from_slice(&payload);
                    if assembled.len() > MAX_MESSAGE {
                        return Err(EdgeError::Protocol("message too large".into()));
                    }
                    if fin {
                        let data = std::mem::take(&mut assembled);
                        return Ok(if assembled_op == 0x1 {
                            Message::Text(String::from_utf8_lossy(&data).into_owned())
                        } else {
                            Message::Binary(data)
                        });
                    }
                }
                _ => return Err(EdgeError::Protocol(format!("unknown opcode {opcode}"))),
            }
        }
    }

    fn parse_frame(&self) -> Result<Option<(bool, u8, Vec<u8>, usize)>, EdgeError> {
        let b = &self.buf;
        if b.len() < 2 {
            return Ok(None);
        }
        let fin = b[0] & 0x80 != 0;
        let opcode = b[0] & 0x0F;
        let masked = b[1] & 0x80 != 0;
        let mut len = (b[1] & 0x7F) as usize;
        let mut pos = 2;
        if len == 126 {
            if b.len() < 4 {
                return Ok(None);
            }
            len = u16::from_be_bytes([b[2], b[3]]) as usize;
            pos = 4;
        } else if len == 127 {
            if b.len() < 10 {
                return Ok(None);
            }
            let l = u64::from_be_bytes([b[2], b[3], b[4], b[5], b[6], b[7], b[8], b[9]]);
            if l > MAX_MESSAGE as u64 {
                return Err(EdgeError::Protocol("frame too large".into()));
            }
            len = l as usize;
            pos = 10;
        }
        let mask = if masked {
            if b.len() < pos + 4 {
                return Ok(None);
            }
            let m = [b[pos], b[pos + 1], b[pos + 2], b[pos + 3]];
            pos += 4;
            Some(m)
        } else {
            None
        };
        if b.len() < pos + len {
            return Ok(None);
        }
        let mut payload = b[pos..pos + len].to_vec();
        if let Some(m) = mask {
            for (i, x) in payload.iter_mut().enumerate() {
                *x ^= m[i % 4];
            }
        }
        Ok(Some((fin, opcode, payload, pos + len)))
    }

    pub fn close(mut self) {
        let _ = self.write_frame(0x8, &1000u16.to_be_bytes());
    }
}

fn find(hay: &[u8], needle: &[u8]) -> Option<usize> {
    hay.windows(needle.len()).position(|w| w == needle)
}
