pub mod doh;
pub mod packet;

use once_cell::sync::Lazy;
use std::os::unix::io::RawFd;
use std::collections::VecDeque;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::thread;

struct ActiveTunnel {
    session_id: u64,
    wake_write_fd: RawFd,
    resolver: Arc<doh::DohResolver>,
    join_handle: Option<thread::JoinHandle<()>>,
}

static SESSION_SEQ: AtomicU64 = AtomicU64::new(1);
static QUERIES_OK: AtomicU64 = AtomicU64::new(0);
static QUERIES_FAIL: AtomicU64 = AtomicU64::new(0);
static ACTIVE_TUNNEL: Lazy<Mutex<Option<ActiveTunnel>>> = Lazy::new(|| Mutex::new(None));
static FALLBACK_ENABLED: AtomicBool = AtomicBool::new(true);
static LOG_ENABLED: AtomicBool = AtomicBool::new(false);
static UNCLOAK_ENABLED: AtomicBool = AtomicBool::new(false);
static UNCLOAKED: AtomicU64 = AtomicU64::new(0);

/// Turns on checking CNAME targets against the ad-block lists (set from Shields).
pub fn set_uncloak(on: bool) {
    UNCLOAK_ENABLED.store(on, Ordering::Relaxed);
}

pub fn uncloaked_count() -> u64 {
    UNCLOAKED.load(Ordering::Relaxed)
}

/// Last two labels, or three for short second-level parts like co.uk / com.vn (good enough to tell sites apart).
fn site_of(host: &str) -> &str {
    let parts: Vec<&str> = host.split('.').collect();
    if parts.len() <= 2 {
        return host;
    }
    let sld = parts[parts.len() - 2];
    let keep = if sld.len() <= 3 && parts[parts.len() - 1].len() == 2 { 3 } else { 2 };
    let skip: usize = parts[..parts.len() - keep].iter().map(|p| p.len() + 1).sum();
    &host[skip..]
}

/// A tracker hidden behind the site's own name: some CNAME target on another site is on a block list.
fn cloaked_tracker(qname: &str, resp: &[u8]) -> Option<String> {
    if !UNCLOAK_ENABLED.load(Ordering::Relaxed) || qname.is_empty() {
        return None;
    }
    let own = site_of(qname);
    for target in packet::extract_cname_targets(resp) {
        if site_of(&target) == own {
            continue;
        }
        let verdict = crate::adblock_engine::check_request(&format!("https://{target}/"), &format!("https://{qname}/"), "other");
        if !verdict.is_empty() {
            return Some(target);
        }
    }
    None
}
const LOG_CAP: usize = 300;
/// Recent lookups, memory only, filled only while the user has the log turned on.
static QUERY_LOG: Lazy<Mutex<VecDeque<String>>> = Lazy::new(|| Mutex::new(VecDeque::with_capacity(LOG_CAP)));

pub fn set_options(fallback: bool, log: bool) {
    FALLBACK_ENABLED.store(fallback, Ordering::Relaxed);
    LOG_ENABLED.store(log, Ordering::Relaxed);
    if !log {
        clear_log();
    }
}

pub fn clear_log() {
    if let Ok(mut l) = QUERY_LOG.lock() {
        l.clear();
    }
}

/// Newest first, one line each: `unix_ms \t name \t type \t status \t ms`.
pub fn query_log() -> String {
    QUERY_LOG
        .lock()
        .map(|l| l.iter().rev().cloned().collect::<Vec<_>>().join("\n"))
        .unwrap_or_default()
}

fn record_query(query: &[u8], status: &str, ms: u64) {
    if !LOG_ENABLED.load(Ordering::Relaxed) {
        return;
    }
    let name = packet::extract_qname_lower(query).unwrap_or_default();
    let qtype = match query_type(query) {
        Some(1) => "A".to_string(),
        Some(28) => "AAAA".to_string(),
        Some(5) => "CNAME".to_string(),
        Some(65) => "HTTPS".to_string(),
        Some(64) => "SVCB".to_string(),
        Some(12) => "PTR".to_string(),
        Some(16) => "TXT".to_string(),
        Some(15) => "MX".to_string(),
        Some(t) => t.to_string(),
        None => "?".to_string(),
    };
    let now_ms = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0);
    let line = format!("{now_ms}\t{name}\t{qtype}\t{status}\t{ms}");
    if let Ok(mut l) = QUERY_LOG.lock() {
        if l.len() >= LOG_CAP {
            l.pop_front();
        }
        l.push_back(line);
    }
}

/// QTYPE of the first question (after the 12-byte header and the name).
fn query_type(query: &[u8]) -> Option<u16> {
    let mut i = 12usize;
    loop {
        let len = *query.get(i)? as usize;
        if len == 0 {
            i += 1;
            break;
        }
        if len & 0xC0 != 0 {
            i += 2;
            break;
        }
        i += 1 + len;
    }
    Some(u16::from_be_bytes([*query.get(i)?, *query.get(i + 1)?]))
}

/// "ok", "blocked" (filtering resolver answered 0.0.0.0 / ::), "nx" (no such name) or "err".
fn classify_answer(resp: &[u8]) -> &'static str {
    if resp.len() < 12 {
        return "err";
    }
    match resp[3] & 0x0f {
        0 => {}
        3 => return "nx",
        _ => return "err",
    }
    if doh::extract_first_ipv4(resp).map(|ip| ip.is_unspecified()).unwrap_or(false)
        || doh::extract_first_ipv6(resp).map(|ip| ip.is_unspecified()).unwrap_or(false)
    {
        return "blocked";
    }
    "ok"
}

pub fn get_stats() -> (u64, u64, u64) {
    (
        QUERIES_OK.load(Ordering::Relaxed),
        QUERIES_FAIL.load(Ordering::Relaxed),
        doh::FALLBACK_USED.load(Ordering::Relaxed),
    )
}

pub fn test_provider(provider: &str, custom_url: &str) -> Result<u64, String> {
    let ep = doh::resolve_endpoint_checked(provider, custom_url)?;
    let resolver = doh::DohResolver::new(ep);
    let query: [u8; 29] = [
        0x42, 0x24, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
        7, b'e', b'x', b'a', b'm', b'p', b'l', b'e', 3, b'c', b'o', b'm', 0,
        0x00, 0x01, 0x00, 0x01,
    ];
    let t0 = std::time::Instant::now();
    if resolver.resolve(&query, &|_| true).is_some() {
        Ok(t0.elapsed().as_millis() as u64)
    } else {
        Err("Upstream DoH unreachable".to_string())
    }
}

/// Stop any running DNS VPN tunnel cleanly by writing to its wakeup pipe
/// and waiting for the reader thread to close `dup_tun` so Android releases `tun0` immediately.
pub fn stop_tunnel() {
    let prev = ACTIVE_TUNNEL.lock().ok().and_then(|mut g| g.take());
    if let Some(mut t) = prev {
        let b = [1u8];
        unsafe {
            libc::write(t.wake_write_fd, b.as_ptr() as *const libc::c_void, 1);
            libc::close(t.wake_write_fd);
        }
        t.resolver.flush_pool();
        if let Some(handle) = t.join_handle.take() {
            let _ = handle.join();
        }
    }
}

pub fn is_tunnel_running() -> bool {
    ACTIVE_TUNNEL.lock().map(|g| g.is_some()).unwrap_or(false)
}

pub fn notify_network_changed() {
    if let Ok(guard) = ACTIVE_TUNNEL.lock() {
        if let Some(ref t) = *guard {
            t.resolver.flush_pool();
        }
    }
}

/// Start a new TUN DNS loop on a duplicated fd with strict `session_id` isolation
/// (an exiting old reader thread can NEVER tear down a newly started tunnel!).
pub fn start_tunnel<F>(tun_fd: RawFd, provider: &str, custom_url: &str, protect_fd: F) -> bool
where
    F: Fn(i32) -> bool + Send + Sync + 'static,
{
    stop_tunnel();

    let dup_tun = unsafe { libc::dup(tun_fd) };
    if dup_tun < 0 {
        return false;
    }

    let mut pipe_fds = [0i32; 2];
    if unsafe { libc::pipe(pipe_fds.as_mut_ptr()) } != 0 {
        unsafe { libc::close(dup_tun) };
        return false;
    }
    let wake_read_fd = pipe_fds[0];
    let wake_write_fd = pipe_fds[1];

    let Ok(ep) = doh::resolve_endpoint_checked(provider, custom_url) else {
        unsafe {
            libc::close(dup_tun);
            libc::close(wake_read_fd);
            libc::close(wake_write_fd);
        }
        return false;
    };
    QUERIES_OK.store(0, Ordering::Relaxed);
    QUERIES_FAIL.store(0, Ordering::Relaxed);
    doh::FALLBACK_USED.store(0, Ordering::Relaxed);
    clear_log();
    let fallback = if FALLBACK_ENABLED.load(Ordering::Relaxed) { Some(doh::fallback_for(&ep)) } else { None };
    let resolver = Arc::new(doh::DohResolver::with_fallback(ep, fallback));
    let session_id = SESSION_SEQ.fetch_add(1, Ordering::SeqCst);

    if let Ok(mut guard) = ACTIVE_TUNNEL.lock() {
        *guard = Some(ActiveTunnel {
            session_id,
            wake_write_fd,
            resolver: resolver.clone(),
            join_handle: None,
        });
    }

    let protect_arc = Arc::new(protect_fd);
    let write_lock = Arc::new(Mutex::new(()));

    let spawned = thread::Builder::new()
        .name(format!("yue-dns-tun-{session_id}"))
        .spawn(move || {
            run_poll_loop(dup_tun, wake_read_fd, session_id, resolver, protect_arc, write_lock.clone());
            // Clear ACTIVE_TUNNEL under write_lock BEFORE closing dup_tun so no in-flight worker can write to a closed/reused FD!
            let _wguard = write_lock.lock();
            if let Ok(mut guard) = ACTIVE_TUNNEL.lock() {
                if guard.as_ref().map(|t| t.session_id) == Some(session_id) {
                    if let Some(t) = guard.take() {
                        unsafe { libc::close(t.wake_write_fd) };
                    }
                }
            }
            unsafe {
                libc::close(dup_tun);
                libc::close(wake_read_fd);
            }
        });

    match spawned {
        Ok(handle) => {
            if let Ok(mut guard) = ACTIVE_TUNNEL.lock() {
                if let Some(ref mut t) = *guard {
                    if t.session_id == session_id {
                        t.join_handle = Some(handle);
                    }
                }
            }
            true
        }
        Err(_) => {
            stop_tunnel();
            false
        }
    }
}

fn run_poll_loop<F>(
    tun_fd: RawFd,
    wake_read_fd: RawFd,
    session_id: u64,
    resolver: Arc<doh::DohResolver>,
    protect_fd: Arc<F>,
    write_lock: Arc<Mutex<()>>,
) where
    F: Fn(i32) -> bool + Send + Sync + 'static,
{
    let mut buf = [0u8; 4096];
    let mut pfds = [
        libc::pollfd {
            fd: tun_fd,
            events: libc::POLLIN,
            revents: 0,
        },
        libc::pollfd {
            fd: wake_read_fd,
            events: libc::POLLIN,
            revents: 0,
        },
    ];

    let inflight = Arc::new(AtomicU64::new(0));

    loop {
        pfds[0].revents = 0;
        pfds[1].revents = 0;
        let rc = unsafe { libc::poll(pfds.as_mut_ptr(), 2, -1) };
        if rc < 0 {
            let err = std::io::Error::last_os_error();
            if err.kind() == std::io::ErrorKind::Interrupted {
                continue;
            }
            break;
        }
        if (pfds[1].revents & (libc::POLLIN | libc::POLLHUP | libc::POLLERR)) != 0 {
            break;
        }
        if (pfds[0].revents & libc::POLLIN) == 0 {
            if (pfds[0].revents & (libc::POLLERR | libc::POLLHUP | libc::POLLNVAL)) != 0 {
                break;
            }
            continue;
        }

        let n = unsafe { libc::read(tun_fd, buf.as_mut_ptr() as *mut libc::c_void, buf.len()) };
        if n < 0 {
            if std::io::Error::last_os_error().kind() == std::io::ErrorKind::Interrupted {
                continue;
            }
            break;
        }
        if n == 0 {
            break;
        }
        let Some(query) = packet::parse_tun_dns_query(&buf[..n as usize]) else {
            if let Some(rst_pkt) = packet::build_tun_tcp_rst_reply(&buf[..n as usize]) {
                write_tun_packet(tun_fd, session_id, &write_lock, &rst_pkt);
            }
            continue;
        };

        // Fast fail local/mDNS suffixes (.local/.lan/.home.arpa) so local/captive flows never stall on public DoH
        if let Some(qname) = packet::extract_qname_lower(&query.payload) {
            if qname == "localhost"
                || qname.ends_with(".local")
                || qname.ends_with(".lan")
                || qname.ends_with(".internal")
                || qname.ends_with(".home.arpa")
            {
                if let Some(sf) = packet::build_servfail_reply(&query.payload) {
                    if let Some(reply_pkt) = packet::build_tun_dns_reply(&query, &sf) {
                        write_tun_packet(tun_fd, session_id, &write_lock, &reply_pkt);
                    }
                }
                continue;
            }
        }

        // Bound concurrency to 12 in-flight DNS queries (emit SERVFAIL instead of silently stalling)
        if inflight.load(Ordering::Relaxed) >= 12 {
            if let Some(sf) = packet::build_servfail_reply(&query.payload) {
                if let Some(reply_pkt) = packet::build_tun_dns_reply(&query, &sf) {
                    write_tun_packet(tun_fd, session_id, &write_lock, &reply_pkt);
                }
            }
            continue;
        }
        inflight.fetch_add(1, Ordering::Relaxed);
        let guard_counter = InflightGuard(inflight.clone());
        let res_cl = resolver.clone();
        let prot_cl = protect_fd.clone();
        let wlock = write_lock.clone();
        let q_fail = query.payload.clone();
        let q_meta = query.clone();

        let spawned = thread::Builder::new()
            .name("yue-doh-q".into())
            .spawn(move || {
                let _guard = guard_counter;
                let t0 = std::time::Instant::now();
                let resolved = res_cl.resolve(&query.payload, &*prot_cl);
                let ms = t0.elapsed().as_millis() as u64;
                let dns_resp = match resolved {
                    Some(bytes) => {
                        QUERIES_OK.fetch_add(1, Ordering::Relaxed);
                        let qname = packet::extract_qname_lower(&query.payload).unwrap_or_default();
                        if cloaked_tracker(&qname, &bytes).is_some() {
                            UNCLOAKED.fetch_add(1, Ordering::Relaxed);
                            record_query(&query.payload, "cname", ms);
                            packet::build_nxdomain_reply(&query.payload)
                        } else {
                            record_query(&query.payload, classify_answer(&bytes), ms);
                            Some(bytes)
                        }
                    }
                    None => {
                        QUERIES_FAIL.fetch_add(1, Ordering::Relaxed);
                        record_query(&query.payload, "err", ms);
                        packet::build_servfail_reply(&query.payload)
                    }
                };
                if let Some(resp_bytes) = dns_resp {
                    if let Some(reply_pkt) = packet::build_tun_dns_reply(&query, &resp_bytes) {
                        write_tun_packet(tun_fd, session_id, &wlock, &reply_pkt);
                    }
                }
            });
        if spawned.is_err() {
            if let Some(sf) = packet::build_servfail_reply(&q_fail) {
                if let Some(reply_pkt) = packet::build_tun_dns_reply(&q_meta, &sf) {
                    write_tun_packet(tun_fd, session_id, &write_lock, &reply_pkt);
                }
            }
        }
    }
}

struct InflightGuard(Arc<AtomicU64>);
impl Drop for InflightGuard {
    fn drop(&mut self) {
        self.0.fetch_sub(1, Ordering::Relaxed);
    }
}

fn write_tun_packet(tun_fd: RawFd, session_id: u64, wlock: &Mutex<()>, pkt: &[u8]) {
    if let Ok(_g) = wlock.lock() {
        let still_active = ACTIVE_TUNNEL
            .lock()
            .ok()
            .and_then(|g| g.as_ref().map(|t| t.session_id == session_id))
            .unwrap_or(false);
        if still_active {
            unsafe {
                libc::write(tun_fd, pkt.as_ptr() as *const libc::c_void, pkt.len());
            }
        }
    }
}

#[cfg(test)]
mod log_tests {
    use super::*;

    #[test]
    fn qtype_and_classify() {
        let q: [u8; 29] = [
            0x42, 0x24, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            7, b'e', b'x', b'a', b'm', b'p', b'l', b'e', 3, b'c', b'o', b'm', 0,
            0x00, 0x1c, 0x00, 0x01,
        ];
        assert_eq!(query_type(&q), Some(28));
        let mut nx = q.to_vec();
        nx[2] = 0x81;
        nx[3] = 0x83;
        assert_eq!(classify_answer(&nx), "nx");
        set_options(true, true);
        record_query(&q, "ok", 12);
        let log = query_log();
        assert!(log.contains("\texample.com\tAAAA\tok\t12"), "{log}");
        set_options(true, false);
        assert!(query_log().is_empty());
    }

    #[test]
    fn site_grouping() {
        assert_eq!(site_of("metrics.shop.com"), "shop.com");
        assert_eq!(site_of("a.b.example.co.uk"), "example.co.uk");
        assert_eq!(site_of("tin.vnexpress.net"), "vnexpress.net");
        assert_eq!(site_of("x.com.vn"), "x.com.vn");
        assert_eq!(site_of("localhost"), "localhost");
    }
}
