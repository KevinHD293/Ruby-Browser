pub mod adblock_engine;
pub mod ai_core;
pub mod dns_vpn;
pub mod edge_tts;
pub mod hls;
pub mod media_sniffer;
pub mod mp3_enc;
pub mod net_bypass;
pub mod qr_scanner;
pub mod scriptlets;
pub mod url_engine;
pub mod userscripts;

use jni::objects::{GlobalRef, JByteArray, JClass, JObject, JString, JValue};
use jni::sys::{jboolean, jint, jlong};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

fn read_jstring(env: &mut JNIEnv, s: JString) -> String {
    if s.is_null() {
        return String::new();
    }
    env.get_string(&s)
        .map(|js| js.into())
        .unwrap_or_default()
}

fn to_jstring<'a>(env: &mut JNIEnv<'a>, val: &str) -> JString<'a> {
    env.new_string(val).unwrap_or_default()
}

fn safe_string<'a, F>(env: &mut JNIEnv<'a>, fallback: &str, f: F) -> JString<'a>
where
    F: FnOnce(&mut JNIEnv<'a>) -> String,
{
    let result = catch_unwind(AssertUnwindSafe(|| f(env)));
    match result {
        Ok(val) => to_jstring(env, &val),
        Err(_) => to_jstring(env, fallback),
    }
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeCoreVersion<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
) -> JString<'a> {
    to_jstring(&mut env, concat!("yue-core/", env!("CARGO_PKG_VERSION")))
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeClassifyInput<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    raw: JString<'a>,
    search_template: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "yue://newtab", |e| {
        let r = read_jstring(e, raw);
        let tpl = read_jstring(e, search_template);
        url_engine::classify_input(&r, &tpl)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeExtractHost<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    raw: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let r = read_jstring(e, raw);
        url_engine::extract_host(&r)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeExtractOrigin<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    raw: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let r = read_jstring(e, raw);
        url_engine::extract_origin(&r)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeExtractRegistrableDomain<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    raw: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let r = read_jstring(e, raw);
        url_engine::extract_registrable_domain(&r)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeIsLoopbackOrPrivate<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    raw: JString<'a>,
) -> jboolean {
    let ok = catch_unwind(AssertUnwindSafe(|| {
        let r = read_jstring(&mut env, raw);
        url_engine::is_loopback_or_private(&r)
    }))
    .unwrap_or(false);
    if ok { 1 } else { 0 }
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeStripTrackingParams<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    raw: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let r = read_jstring(e, raw);
        url_engine::strip_tracking_params(&r)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeExtractIntentFallbackUrl<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    intent_uri: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let r = read_jstring(e, intent_uri);
        url_engine::extract_intent_fallback_url(&r)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeSanitizeQrPayload<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    raw: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "TEXT\n", |e| {
        let r = read_jstring(e, raw);
        url_engine::sanitize_qr_payload(&r)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeFormatDisplayHost<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    raw: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let r = read_jstring(e, raw);
        url_engine::format_display_host(&r)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeDecodeQrLuma<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    luma_arr: JByteArray<'a>,
    width: jint,
    height: jint,
    row_stride: jint,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        if luma_arr.is_null() || width <= 0 || height <= 0 || row_stride < width {
            return String::new();
        }
        let Ok(bytes) = e.convert_byte_array(&luma_arr) else {
            return String::new();
        };
        qr_scanner::decode_qr_luma(&bytes, width as usize, height as usize, row_stride as usize)
            .unwrap_or_default()
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeClassifyMediaResource<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    url_str: JString<'a>,
    sec_fetch_dest: JString<'a>,
    accept_header: JString<'a>,
    content_type: JString<'a>,
    confirmed_hls: jboolean,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let u = read_jstring(e, url_str);
        let d = read_jstring(e, sec_fetch_dest);
        let a = read_jstring(e, accept_header);
        let c = read_jstring(e, content_type);
        media_sniffer::classify_to_tsv(&u, &d, &a, &c, confirmed_hls != 0)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAdblockLoadSnapshot<'a>(
    env: JNIEnv<'a>,
    _class: JClass<'a>,
    data: JByteArray<'a>,
) -> jboolean {
    let ok = catch_unwind(AssertUnwindSafe(|| {
        if data.is_null() {
            return false;
        }
        let Ok(bytes) = env.convert_byte_array(&data) else {
            return false;
        };
        adblock_engine::load_snapshot(&bytes)
    }))
    .unwrap_or(false);
    if ok { 1 } else { 0 }
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAdblockCompileRules<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    rules_text: JString<'a>,
) -> jint {
    catch_unwind(AssertUnwindSafe(|| {
        let txt = read_jstring(&mut env, rules_text);
        adblock_engine::compile_and_load_rules(&txt) as jint
    }))
    .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAdblockCompileCustomRules<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    rules_text: JString<'a>,
) -> jint {
    catch_unwind(AssertUnwindSafe(|| {
        let txt = read_jstring(&mut env, rules_text);
        adblock_engine::compile_and_load_custom_rules(&txt) as jint
    }))
    .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAdblockCompileFilterSets<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    trusted_text: JString<'a>,
    untrusted_text: JString<'a>,
) -> jint {
    catch_unwind(AssertUnwindSafe(|| {
        let tr = read_jstring(&mut env, trusted_text);
        let un = read_jstring(&mut env, untrusted_text);
        adblock_engine::compile_and_load_filter_sets(&tr, &un) as jint
    }))
    .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAdblockSerializeSnapshot<'a>(
    env: JNIEnv<'a>,
    _class: JClass<'a>,
) -> JByteArray<'a> {
    let bytes = catch_unwind(AssertUnwindSafe(adblock_engine::serialize_snapshot)).unwrap_or_default();
    env.byte_array_from_slice(&bytes).unwrap_or_default()
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAdblockCheckRequest<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    url: JString<'a>,
    source_url: JString<'a>,
    request_type: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let u = read_jstring(e, url);
        let s = read_jstring(e, source_url);
        let t = read_jstring(e, request_type);
        adblock_engine::check_request(&u, &s, &t)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAdblockGetCosmeticCss<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    page_url: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let u = read_jstring(e, page_url);
        adblock_engine::get_cosmetic_css(&u)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAdblockGetScriptlets<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    page_url: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let u = read_jstring(e, page_url);
        adblock_engine::get_cosmetic_scriptlets(&u)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAdblockGetCosmeticBundle<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    page_url: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let u = read_jstring(e, page_url);
        adblock_engine::get_cosmetic_bundle_json(&u)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAdblockCountValidRules<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    rules_text: JString<'a>,
) -> jint {
    catch_unwind(AssertUnwindSafe(|| {
        let txt = read_jstring(&mut env, rules_text);
        adblock_engine::count_valid_rules(&txt) as jint
    }))
    .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeDnsStartTunnel<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    tun_fd: jint,
    provider: JString<'a>,
    custom_url: JString<'a>,
    vpn_service_obj: JObject<'a>,
) -> jboolean {
    let ok = catch_unwind(AssertUnwindSafe(|| {
        let prov = read_jstring(&mut env, provider);
        let cust = read_jstring(&mut env, custom_url);
        let Ok(jvm) = env.get_java_vm() else { return false };
        let Ok(vpn_ref): Result<GlobalRef, _> = env.new_global_ref(vpn_service_obj) else {
            return false;
        };
        dns_vpn::start_tunnel(tun_fd, &prov, &cust, move |raw_fd: i32| {
            let Ok(mut e) = jvm.attach_current_thread() else {
                return false;
            };
            e.call_method(vpn_ref.as_obj(), "protect", "(I)Z", &[JValue::Int(raw_fd)])
                .and_then(|v| v.z())
                .unwrap_or(false)
        })
    }))
    .unwrap_or(false);
    if ok { 1 } else { 0 }
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeDnsStopTunnel<'a>(
    _env: JNIEnv<'a>,
    _class: JClass<'a>,
) {
    let _ = catch_unwind(AssertUnwindSafe(dns_vpn::stop_tunnel));
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeDnsIsTunnelRunning<'a>(
    _env: JNIEnv<'a>,
    _class: JClass<'a>,
) -> jboolean {
    let active = catch_unwind(AssertUnwindSafe(dns_vpn::is_tunnel_running)).unwrap_or(false);
    if active { 1 } else { 0 }
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeDnsNotifyNetworkChanged<'a>(
    _env: JNIEnv<'a>,
    _class: JClass<'a>,
) {
    let _ = catch_unwind(AssertUnwindSafe(dns_vpn::notify_network_changed));
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeDnsGetStats<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
) -> JString<'a> {
    safe_string(&mut env, "0\t0\t0", |_| {
        let (ok, fail, fallback) = dns_vpn::get_stats();
        format!("{ok}\t{fail}\t{fallback}")
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeDnsSetOptions<'a>(
    _env: JNIEnv<'a>,
    _class: JClass<'a>,
    fallback: jboolean,
    log: jboolean,
) {
    let _ = catch_unwind(|| dns_vpn::set_options(fallback != 0, log != 0));
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeDnsSetUncloak<'a>(
    _env: JNIEnv<'a>,
    _class: JClass<'a>,
    on: jboolean,
) {
    let _ = catch_unwind(|| dns_vpn::set_uncloak(on != 0));
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeDnsUncloakedCount<'a>(
    _env: JNIEnv<'a>,
    _class: JClass<'a>,
) -> jlong {
    catch_unwind(dns_vpn::uncloaked_count).unwrap_or(0) as jlong
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeDnsQueryLog<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |_| dns_vpn::query_log())
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeDnsClearLog<'a>(
    _env: JNIEnv<'a>,
    _class: JClass<'a>,
) {
    let _ = catch_unwind(dns_vpn::clear_log);
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeDnsTestProvider<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    provider: JString<'a>,
    custom_url: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "ERR", |e| {
        let prov = read_jstring(e, provider);
        let cust = read_jstring(e, custom_url);
        match dns_vpn::test_provider(&prov, &cust) {
            Ok(ms) => format!("OK\t{ms}"),
            Err(_) => "ERR".to_string(),
        }
    })
}

/// Sets the resolver and the hosts (one per line) the local proxy serves, starts it, returns its port.
#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeBypassStart<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    provider: JString<'a>,
    custom_url: JString<'a>,
    hosts: JString<'a>,
) -> jint {
    catch_unwind(AssertUnwindSafe(|| {
        let prov = read_jstring(&mut env, provider);
        let cust = read_jstring(&mut env, custom_url);
        let list = read_jstring(&mut env, hosts);
        net_bypass::configure(&prov, &cust);
        net_bypass::set_hosts(&list);
        net_bypass::start() as jint
    }))
    .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeBypassDiagnose<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    host: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "DOWN", |e| {
        let h = read_jstring(e, host);
        net_bypass::diagnose(&h).to_string()
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeHlsDownloadToFd<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    task_id: jlong,
    playlist_url: JString<'a>,
    referer_url: JString<'a>,
    cookie: JString<'a>,
    user_agent: JString<'a>,
    out_fd: jint,
    resume_segs: jint,
    resume_bytes: jlong,
    progress_cb: JObject<'a>,
) -> JString<'a> {
    safe_string(&mut env, "ERR\tUnexpected panic", |e| {
        let pl = read_jstring(e, playlist_url);
        let rf = read_jstring(e, referer_url);
        let ck = read_jstring(e, cookie);
        let ua = read_jstring(e, user_agent);
        let jvm = e.get_java_vm().ok();
        let cb_ref = if !progress_cb.is_null() {
            e.new_global_ref(progress_cb).ok()
        } else {
            None
        };
        let segs = resume_segs.max(0) as u32;
        let from = resume_bytes.max(0) as u64;
        let res = hls::download_hls_to_fd(task_id, &pl, &rf, &ck, &ua, out_fd, segs, from, |pct, bytes, done, total| {
            if let (Some(ref vm), Some(ref gcb)) = (&jvm, &cb_ref) {
                if let Ok(mut je) = vm.attach_current_thread() {
                    let _ = je.call_method(
                        gcb.as_obj(),
                        "onProgress",
                        "(IJII)V",
                        &[
                            JValue::Int(pct as i32),
                            JValue::Long(bytes as i64),
                            JValue::Int(done as i32),
                            JValue::Int(total as i32),
                        ],
                    );
                }
            }
        });
        match res {
            Ok((total_bytes, is_fmp4)) => format!("OK\t{total_bytes}\t{}", if is_fmp4 { 1 } else { 0 }),
            Err(msg) => format!("ERR\t{msg}"),
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeHlsInspectMaster<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    playlist_url: JString<'a>,
    referer_url: JString<'a>,
    cookie: JString<'a>,
    user_agent: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "SINGLE", |e| {
        let pl = read_jstring(e, playlist_url);
        let rf = read_jstring(e, referer_url);
        let ck = read_jstring(e, cookie);
        let ua = read_jstring(e, user_agent);
        hls::inspect_master_tsv(&pl, &rf, &ck, &ua)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeHlsCancel<'a>(
    _env: JNIEnv<'a>,
    _class: JClass<'a>,
    task_id: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| hls::cancel_task(task_id)));
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeUserscriptParseMeta<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    script_text: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let code = read_jstring(e, script_text);
        userscripts::parse_metadata_tsv(&code)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeUserscriptMatchUrl<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    url_str: JString<'a>,
    match_lines: JString<'a>,
    include_lines: JString<'a>,
    exclude_lines: JString<'a>,
) -> jboolean {
    let ok = catch_unwind(AssertUnwindSafe(|| {
        let u = read_jstring(&mut env, url_str);
        let m = read_jstring(&mut env, match_lines);
        let i = read_jstring(&mut env, include_lines);
        let ex = read_jstring(&mut env, exclude_lines);
        userscripts::url_matches_script(&u, &m, &i, &ex)
    }))
    .unwrap_or(false);
    if ok { 1 } else { 0 }
}

// ── Yue Edge TTS ─────────────────────────────────────────────────────────────

struct JniEdgeSink<'e, 'a> {
    env: &'e mut JNIEnv<'a>,
    cb: &'e JObject<'a>,
}

impl edge_tts::Sink for JniEdgeSink<'_, '_> {
    fn pcm(&mut self, samples: &[i16], sample_rate: u32) -> bool {
        let env = &mut *self.env;
        let Ok(arr) = env.new_short_array(samples.len() as i32) else { return false };
        if env.set_short_array_region(&arr, 0, samples).is_err() {
            let _ = env.delete_local_ref(arr);
            return false;
        }
        let keep = env
            .call_method(self.cb, "onPcm", "([SI)Z", &[JValue::Object(&arr), JValue::Int(sample_rate as i32)])
            .and_then(|v| v.z())
            .unwrap_or(false);
        let _ = env.delete_local_ref(arr);
        if env.exception_check().unwrap_or(false) {
            let _ = env.exception_clear();
            return false;
        }
        keep
    }

    fn word(&mut self, offset_samples: u64, duration_samples: u64, text: &str) {
        let env = &mut *self.env;
        let Ok(s) = env.new_string(text) else { return };
        let _ = env.call_method(
            self.cb,
            "onWord",
            "(JJLjava/lang/String;)V",
            &[JValue::Long(offset_samples as i64), JValue::Long(duration_samples as i64), JValue::Object(&s)],
        );
        let _ = env.delete_local_ref(s);
        if env.exception_check().unwrap_or(false) {
            let _ = env.exception_clear();
        }
    }
}

/// Blocks the calling thread while speaking. Returns "OK" or "ERR\t<code>\t<detail>".
#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeEdgeSynthesize<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    task_id: jlong,
    text: JString<'a>,
    voice: JString<'a>,
    rate: JString<'a>,
    pitch: JString<'a>,
    max_attempts: jint,
    callback: JObject<'a>,
) -> JString<'a> {
    let text = read_jstring(&mut env, text);
    let voice = read_jstring(&mut env, voice);
    let rate = read_jstring(&mut env, rate);
    let pitch = read_jstring(&mut env, pitch);
    let result = catch_unwind(AssertUnwindSafe(|| {
        let req = edge_tts::Request { text: &text, voice: &voice, rate: &rate, pitch: &pitch, max_attempts: max_attempts.max(1) as u32 };
        let mut sink = JniEdgeSink { env: &mut env, cb: &callback };
        match edge_tts::synthesize(task_id, &req, &mut sink) {
            Ok(()) => "OK".to_string(),
            Err(e) => format!("ERR\t{}\t{}", e.code(), e.detail().replace(['\t', '\n'], " ")),
        }
    }));
    let out = result.unwrap_or_else(|_| "ERR\tinternal\tpanic".to_string());
    to_jstring(&mut env, &out)
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeEdgeCancel<'a>(
    _env: JNIEnv<'a>,
    _class: JClass<'a>,
    task_id: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| edge_tts::cancel(task_id)));
}

/// "url\nHeader: value\n..." for the voice list request.
#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeEdgeVoicesRequest<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |_| {
        let (url, headers) = edge_tts::voices_request();
        let mut s = url;
        for (k, v) in headers {
            s.push('\n');
            s.push_str(k);
            s.push_str(": ");
            s.push_str(&v);
        }
        s
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAiSealSecret<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    plain: JString<'a>,
    install_salt: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let p = read_jstring(e, plain);
        let salt = read_jstring(e, install_salt);
        ai_core::seal_secret(&p, &salt)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAiUnsealSecret<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    sealed: JString<'a>,
    install_salt: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let s = read_jstring(e, sealed);
        let salt = read_jstring(e, install_salt);
        ai_core::unseal_secret(&s, &salt)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeEncryptBackup<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    plain: JByteArray<'a>,
    password: JString<'a>,
) -> JByteArray<'a> {
    let bytes = catch_unwind(AssertUnwindSafe(|| {
        let Ok(raw) = env.convert_byte_array(&plain) else {
            return Vec::new();
        };
        let pw = read_jstring(&mut env, password);
        ai_core::encrypt_backup(&raw, &pw)
    }))
    .unwrap_or_default();
    env.byte_array_from_slice(&bytes).unwrap_or_default()
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeDecryptBackup<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    blob: JByteArray<'a>,
    password: JString<'a>,
) -> JByteArray<'a> {
    let bytes = catch_unwind(AssertUnwindSafe(|| {
        let Ok(raw) = env.convert_byte_array(&blob) else {
            return Vec::new();
        };
        let pw = read_jstring(&mut env, password);
        ai_core::decrypt_backup(&raw, &pw)
    }))
    .unwrap_or_default();
    env.byte_array_from_slice(&bytes).unwrap_or_default()
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAiParseSseDelta<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    provider: JString<'a>,
    json_str: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let p = read_jstring(e, provider);
        let j = read_jstring(e, json_str);
        ai_core::parse_sse_delta(&p, &j)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAiCleanForSpeech<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    raw: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let r = read_jstring(e, raw);
        ai_core::clean_for_speech(&r)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAiCompressContext<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    raw: JString<'a>,
    max_chars: jint,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let r = read_jstring(e, raw);
        ai_core::compress_web_context(&r, max_chars.max(0) as usize)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAiMatchesEcosystem<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    query: JString<'a>,
) -> jboolean {
    let q = read_jstring(&mut env, query);
    let ok = catch_unwind(AssertUnwindSafe(|| ai_core::matches_ecosystem_query(&q))).unwrap_or(false);
    if ok { 1 } else { 0 }
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAiEvalMath<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    expr: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let s = read_jstring(e, expr);
        ai_core::eval_math_expr(&s)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAiParseSseEvent<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    provider: JString<'a>,
    json_str: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let p = read_jstring(e, provider);
        let j = read_jstring(e, json_str);
        ai_core::parse_sse_event(&p, &j)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAiHtmlToCleanText<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    html: JString<'a>,
    max_chars: jint,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let h = read_jstring(e, html);
        ai_core::html_to_clean_text(&h, max_chars.max(0) as usize)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAiExtractXmlToolCalls<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    text: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let t = read_jstring(e, text);
        ai_core::extract_xml_tool_calls(&t)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAiRankCandidates<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    query: JString<'a>,
    candidates_json: JString<'a>,
    limit: jint,
) -> JString<'a> {
    safe_string(&mut env, "[]", |e| {
        let q = read_jstring(e, query);
        let c = read_jstring(e, candidates_json);
        ai_core::rank_candidates(&q, &c, limit.max(0) as usize)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeLameInit(
    _env: JNIEnv,
    _class: JClass,
    sample_rate: jint,
    channels: jint,
    bitrate_kbps: jint,
) -> jlong {
    catch_unwind(AssertUnwindSafe(|| {
        match mp3_enc::Mp3Encoder::new(sample_rate, channels, bitrate_kbps) {
            Some(enc) => Box::into_raw(Box::new(enc)) as jlong,
            None => 0,
        }
    }))
    .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeLameEncodeInterleaved(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    pcm: JByteArray,
    pcm_bytes: jint,
    out_mp3: JByteArray,
) -> jint {
    if handle == 0 || pcm.is_null() || out_mp3.is_null() || pcm_bytes <= 0 {
        return -1;
    }
    catch_unwind(AssertUnwindSafe(|| {
        let Ok(in_buf) = env.convert_byte_array(&pcm) else {
            return -1;
        };
        let n = (pcm_bytes as usize).min(in_buf.len());
        let out_len = env.get_array_length(&out_mp3).unwrap_or(0).max(0) as usize;
        if out_len == 0 {
            return -1;
        }
        let mut out_buf = vec![0u8; out_len];
        let enc = unsafe { &mut *(handle as *mut mp3_enc::Mp3Encoder) };
        let written = enc.encode_pcm_le(&in_buf[..n], &mut out_buf);
        if written > 0 {
            let signed: Vec<i8> = out_buf[..written as usize].iter().map(|&b| b as i8).collect();
            if env.set_byte_array_region(&out_mp3, 0, &signed).is_err() {
                return -1;
            }
        }
        written
    }))
    .unwrap_or(-1)
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeLameFlush(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    out_mp3: JByteArray,
) -> jint {
    if handle == 0 || out_mp3.is_null() {
        return -1;
    }
    catch_unwind(AssertUnwindSafe(|| {
        let out_len = env.get_array_length(&out_mp3).unwrap_or(0).max(0) as usize;
        if out_len == 0 {
            return -1;
        }
        let mut out_buf = vec![0u8; out_len];
        let enc = unsafe { &mut *(handle as *mut mp3_enc::Mp3Encoder) };
        let written = enc.flush(&mut out_buf);
        if written > 0 {
            let signed: Vec<i8> = out_buf[..written as usize].iter().map(|&b| b as i8).collect();
            if env.set_byte_array_region(&out_mp3, 0, &signed).is_err() {
                return -1;
            }
        }
        written
    }))
    .unwrap_or(-1)
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeLameClose(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle == 0 {
        return;
    }
    let _ = catch_unwind(AssertUnwindSafe(|| unsafe {
        drop(Box::from_raw(handle as *mut mp3_enc::Mp3Encoder));
    }));
}
