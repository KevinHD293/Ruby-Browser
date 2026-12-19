//! Minimal safe wrapper around vendored `libmp3lame` (3.100, LGPL-2.0+) for encoding
//! decoded PCM 16-bit LE audio into MP3 on-device without bundling FFmpeg.

use std::ffi::c_int;
use std::ffi::c_short;
use std::ffi::c_uchar;

#[repr(C)]
struct LameGlobalFlags {
    _private: [u8; 0],
}

extern "C" {
    fn lame_init() -> *mut LameGlobalFlags;
    fn lame_set_in_samplerate(gfp: *mut LameGlobalFlags, sample_rate: c_int) -> c_int;
    fn lame_set_num_channels(gfp: *mut LameGlobalFlags, channels: c_int) -> c_int;
    fn lame_set_brate(gfp: *mut LameGlobalFlags, bitrate_kbps: c_int) -> c_int;
    fn lame_set_quality(gfp: *mut LameGlobalFlags, quality: c_int) -> c_int;
    fn lame_set_mode(gfp: *mut LameGlobalFlags, mode: c_int) -> c_int;
    fn lame_set_VBR(gfp: *mut LameGlobalFlags, vbr_mode: c_int) -> c_int;
    fn lame_set_bWriteVbrTag(gfp: *mut LameGlobalFlags, write_tag: c_int) -> c_int;
    fn lame_init_params(gfp: *mut LameGlobalFlags) -> c_int;
    fn lame_encode_buffer_interleaved(
        gfp: *mut LameGlobalFlags,
        pcm: *mut c_short,
        num_samples: c_int,
        mp3buf: *mut c_uchar,
        mp3buf_size: c_int,
    ) -> c_int;
    fn lame_encode_buffer(
        gfp: *mut LameGlobalFlags,
        buffer_l: *const c_short,
        buffer_r: *const c_short,
        nsamples: c_int,
        mp3buf: *mut c_uchar,
        mp3buf_size: c_int,
    ) -> c_int;
    fn lame_encode_flush(
        gfp: *mut LameGlobalFlags,
        mp3buf: *mut c_uchar,
        size: c_int,
    ) -> c_int;
    fn lame_close(gfp: *mut LameGlobalFlags) -> c_int;
}

const MODE_JOINT_STEREO: c_int = 1;
const MODE_MONO: c_int = 3;
const VBR_OFF: c_int = 0;

pub struct Mp3Encoder {
    gfp: *mut LameGlobalFlags,
    channels: usize,
}

unsafe impl Send for Mp3Encoder {}

impl Mp3Encoder {
    pub fn new(sample_rate: i32, channels: i32, bitrate_kbps: i32) -> Option<Self> {
        if !(8_000..=48_000).contains(&sample_rate) {
            return None;
        }
        let ch = channels.clamp(1, 2);
        let br = bitrate_kbps.clamp(64, 320);
        unsafe {
            let gfp = lame_init();
            if gfp.is_null() {
                return None;
            }
            lame_set_in_samplerate(gfp, sample_rate);
            lame_set_num_channels(gfp, ch);
            lame_set_mode(gfp, if ch == 1 { MODE_MONO } else { MODE_JOINT_STEREO });
            lame_set_VBR(gfp, VBR_OFF);
            lame_set_brate(gfp, br);
            // quality 5 = fast & clean balance for mobile CPU
            lame_set_quality(gfp, 5);
            lame_set_bWriteVbrTag(gfp, 0);
            if lame_init_params(gfp) < 0 {
                lame_close(gfp);
                return None;
            }
            Some(Self {
                gfp,
                channels: ch as usize,
            })
        }
    }

    pub fn encode_pcm_le(&mut self, pcm_le: &[u8], out: &mut [u8]) -> i32 {
        if self.gfp.is_null() || out.is_empty() {
            return -1;
        }
        let total_samples = pcm_le.len() / 2;
        if total_samples == 0 {
            return 0;
        }
        let samples_per_ch = total_samples / self.channels;
        if samples_per_ch == 0 {
            return 0;
        }
        let mut pcm_i16 = Vec::with_capacity(samples_per_ch * self.channels);
        for chunk in pcm_le[..samples_per_ch * self.channels * 2].chunks_exact(2) {
            pcm_i16.push(i16::from_le_bytes([chunk[0], chunk[1]]));
        }
        unsafe {
            if self.channels == 1 {
                lame_encode_buffer(
                    self.gfp,
                    pcm_i16.as_ptr(),
                    std::ptr::null(),
                    samples_per_ch as c_int,
                    out.as_mut_ptr(),
                    out.len() as c_int,
                )
            } else {
                lame_encode_buffer_interleaved(
                    self.gfp,
                    pcm_i16.as_mut_ptr(),
                    samples_per_ch as c_int,
                    out.as_mut_ptr(),
                    out.len() as c_int,
                )
            }
        }
    }

    pub fn flush(&mut self, out: &mut [u8]) -> i32 {
        if self.gfp.is_null() || out.is_empty() {
            return -1;
        }
        unsafe { lame_encode_flush(self.gfp, out.as_mut_ptr(), out.len() as c_int) }
    }
}

impl Drop for Mp3Encoder {
    fn drop(&mut self) {
        if !self.gfp.is_null() {
            unsafe {
                lame_close(self.gfp);
            }
            self.gfp = std::ptr::null_mut();
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn encodes_stereo_sine_wave_to_valid_mp3_frames() {
        let sr = 44_100i32;
        let mut enc = Mp3Encoder::new(sr, 2, 192).expect("lame init");
        let n_frames = (sr / 2) as usize; // 0.5 sec
        let mut pcm = Vec::with_capacity(n_frames * 4);
        for i in 0..n_frames {
            let t = i as f32 / sr as f32;
            let s = ((2.0 * std::f32::consts::PI * 440.0 * t).sin() * 16_000.0) as i16;
            pcm.extend_from_slice(&s.to_le_bytes());
            pcm.extend_from_slice(&s.to_le_bytes());
        }
        let mut mp3 = vec![0u8; n_frames * 2 + 16_384];
        let n1 = enc.encode_pcm_le(&pcm, &mut mp3);
        assert!(n1 >= 0, "encode failed: {n1}");
        let n2 = enc.flush(&mut mp3[n1 as usize..]);
        assert!(n2 >= 0, "flush failed: {n2}");
        let total = (n1 + n2) as usize;
        assert!(total > 8_000, "unexpectedly small mp3: {total} bytes");
        // First valid MPEG-1 Layer III frame sync word: 0xFF 0xFB (or 0xFF 0xFA)
        assert_eq!(mp3[0], 0xFF);
        assert_eq!(mp3[1] & 0xE0, 0xE0);
    }

    #[test]
    fn encodes_mono_pcm_cleanly() {
        let sr = 48_000i32;
        let mut enc = Mp3Encoder::new(sr, 1, 128).expect("lame mono init");
        let pcm = vec![0u8; (sr as usize) * 2 / 4];
        let mut mp3 = vec![0u8; 32_768];
        let n1 = enc.encode_pcm_le(&pcm, &mut mp3);
        let n2 = if n1 >= 0 { enc.flush(&mut mp3[n1 as usize..]) } else { -1 };
        assert!(n1 >= 0 && n2 >= 0 && n1 + n2 > 1_000);
    }
}
