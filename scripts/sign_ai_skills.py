#!/usr/bin/env python3
"""Sign A Yue's skill catalog for Yue Hub.

Reads cloudflare-worker/rules/ai-skills.src.json, checks it against the same rules the app
applies (YueSkillHub.kt), and writes cloudflare-worker/rules/ai-skills.json:
    {"keyId": ..., "payload": "<compact JSON>", "sig": "<base64 DER ECDSA P-256 / SHA-256>"}

The private key never enters the repo. Default path: ~/.config/yue/ai-skills-signing.pem
(override with YUE_SKILLS_KEY). The signature is checked against the public key compiled
into the app before the file is written.

Bump "revision" for every publish and a skill's "version" whenever its text changes;
the app ignores an older revision and keeps a skill whose version did not go up.
Then deploy the worker.
"""
import base64, json, os, re, subprocess, sys, tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "cloudflare-worker/rules/ai-skills.src.json"
OUT = ROOT / "cloudflare-worker/rules/ai-skills.json"
APP = ROOT / "android/app/src/main/java/vn/tp/yue/ai/YueSkillHub.kt"
KEY = Path(os.environ.get("YUE_SKILLS_KEY", Path.home() / ".config/yue/ai-skills-signing.pem"))

def const(name):
    m = re.search(rf"const val {name} = ([0-9* ]+)", APP.read_text())
    return eval(m.group(1))  # digits and * only

def check(src):
    errs = []
    if src.get("schema") != 1: errs.append("schema must be 1")
    if not isinstance(src.get("revision"), int) or src["revision"] <= 0: errs.append("revision must be a positive integer")
    skills = src.get("skills", [])
    if len(skills) > const("MAX_SKILLS"): errs.append("too many skills")
    names = set()
    for s in skills:
        n = s.get("name", "")
        if not re.fullmatch(r"[a-z0-9_]{3,48}", n): errs.append(f"bad name {n!r}")
        if n in names: errs.append(f"duplicate {n}")
        names.add(n)
        if not isinstance(s.get("version"), int) or s["version"] <= 0: errs.append(f"{n}: version must be > 0")
        if not s.get("instructions", "").strip(): errs.append(f"{n}: empty instructions")
        if len(s.get("instructions", "").strip()) > const("MAX_INSTRUCTIONS"): errs.append(f"{n}: instructions too long")
        if len(s.get("triggers", "").strip()) > const("MAX_TRIGGERS"): errs.append(f"{n}: triggers too long")
        for f in ("title", "summary"):
            for lang in ("vi", "en"):
                if not s.get(f, {}).get(lang): errs.append(f"{n}: missing {f}.{lang}")
    return errs

def main():
    src = json.loads(SRC.read_text())
    errs = check(src)
    payload = json.dumps(src, ensure_ascii=False, separators=(",", ":"))
    if len(payload) > const("MAX_PAYLOAD"): errs.append("payload too large")
    if errs:
        sys.exit("ai-skills: " + "; ".join(errs))
    if OUT.exists():
        old = json.loads(json.loads(OUT.read_text())["payload"])
        if src["revision"] <= old["revision"] and json.loads(payload) != old:
            sys.exit(f"ai-skills: content changed, bump revision above {old['revision']}")
    if not KEY.exists():
        sys.exit(f"ai-skills: signing key not found at {KEY}")
    data = payload.encode()
    sig = subprocess.run(["openssl", "dgst", "-sha256", "-sign", str(KEY)], input=data, capture_output=True, check=True).stdout
    pub_b64 = re.search(r'PUBLIC_KEY_B64 =\s*"([^"]+)"', APP.read_text()).group(1)
    with tempfile.TemporaryDirectory() as d:
        pub = Path(d, "pub.der"); pub.write_bytes(base64.b64decode(pub_b64))
        sf = Path(d, "sig"); sf.write_bytes(sig)
        v = subprocess.run(["openssl", "dgst", "-sha256", "-verify", str(pub), "-keyform", "DER", "-signature", str(sf)], input=data, capture_output=True)
        if v.returncode != 0:
            sys.exit("ai-skills: signature does not match the app's public key")
    OUT.write_text(json.dumps({"keyId": "yue-skills-1", "payload": payload, "sig": base64.b64encode(sig).decode()}, ensure_ascii=False) + "\n")
    print(f"ai-skills: revision {src['revision']}, {len(src['skills'])} skills, {len(payload)} bytes -> {OUT.relative_to(ROOT)}")

if __name__ == "__main__":
    main()
