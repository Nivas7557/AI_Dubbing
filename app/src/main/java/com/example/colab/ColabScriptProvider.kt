// File: ColabScriptProvider.kt
// Purpose: Provides the copy-ready single-cell Python script for Option 2 remote GPU workers
// (Colab / Kaggle / HuggingFace / PC) running Demucs, AI4Bharat IndicF5, Seed-VC & FFmpeg FX rack.
package com.example.colab

import android.util.Base64

// Exposes the embedded Python server bootstrap script copied from ColabBridgeScreen.
object ColabScriptProvider {
    // Returns a single-line Python launcher immune to mobile browser newline/indentation stripping.
    fun buildSafeOneLiner(): String {
        val b64 = Base64.encodeToString(
            colabNotebookCellScript.toByteArray(Charsets.UTF_8),
            Base64.NO_WRAP
        )
        return "import base64; exec(base64.b64decode('$b64').decode('utf-8'))"
    }

    val colabNotebookCellScript: String = """
# ============================================================
# VoxDub Cinema 1:1 Voice Clone + MuseTalk v1.5 Lip-Sync (Option 2)
# 100% Free GPU Friendly: Google Colab T4 (15GB) & Kaggle T4x2
# Pipeline: Demucs (Dry Vocals + Clean BGM) -> Auto Speaker Ref Sample
#   Priority 1: User Mic ADR / Acting Guide WAV -> Plachtaa/seed-vc (1:1 emotion + timbre!)
#   Priority 2: User-Selected Engine:
#       - qwen3_telugu_seedvc -> viswamaicoe/Qwen3-TTS-12Hz-1.7B-Telugu (x_vector_only_mode + te2dev)
#       - indicf5_seedvc      -> AI4Bharat/IndicF5 (zero-shot Indic + Whisper ref)
#       - seedvc_only         -> Edge-TTS + Plachtaa/seed-vc timbre clone
#   Timing Matching: Internal pause compaction first -> gentle max 1.14x stretch (NO slo-mo on short cues!)
#   Visual Lip-Sync (when enabled): Active face-shot check -> MuseTalk v1.5 (--use_float16)
# ============================================================
import os, re, subprocess, time, sys
from pathlib import Path

Path("/content").mkdir(parents=True, exist_ok=True)

def sh(cmd, check=True):
    print(f">>> {cmd}")
    return subprocess.run(cmd, shell=True, check=check)

# 1) Core Python deps (keep Colab/Kaggle CUDA torch untouched!)
sh("pip install -q fastapi uvicorn python-multipart demucs soundfile librosa pyrubberband scipy openai-whisper edge-tts transformers accelerate einops uv pyyaml opencv-python-headless")

# 2) Clone Seed-VC & install ONLY non-torch requirements
if not Path("/content/seed-vc").exists():
    sh("git clone -q https://github.com/Plachtaa/seed-vc /content/seed-vc")

req_in = Path("/content/seed-vc/requirements.txt")
req_safe = Path("/content/seed-vc/requirements-colab-safe.txt")
skip_re = re.compile(r"^\s*(torch|torchaudio|torchvision|numpy|scipy)\s*([=<>!~].*)?$", re.I)
if req_in.exists():
    safe_lines = [
        ln for ln in req_in.read_text(encoding="utf-8").splitlines()
        if ln.strip() and not ln.strip().startswith("#") and not skip_re.match(ln.strip())
    ]
    req_safe.write_text("\n".join(safe_lines) + "\n", encoding="utf-8")
    sh(f"pip install -q -r {req_safe}", check=False)

# 3) Install AI4Bharat IndicF5 & Qwen3-TTS without overriding CUDA PyTorch
sh("pip install -q --no-deps git+https://github.com/AI4Bharat/IndicF5.git", check=False)
sh("pip install -q --no-deps vocos f5-tts cached-path", check=False)
try:
    pin_cmd = "import torch; print('torch==' + torch.__version__.split('+')[0])"
    torch_pin = subprocess.check_output([sys.executable, "-c", pin_cmd], text=True).strip()
    pin_file = Path("/content/voxdub_torch_pin.txt")
    pin_file.write_text(torch_pin + "\n", encoding="utf-8")
    sh(f"pip install -q -c {pin_file} qwen-tts", check=False)
except Exception as e:
    print("qwen-tts install skipped:", e)

# 4) Install cloudflared tunnel binary
if not Path("/usr/local/bin/cloudflared").exists():
    sh("wget -q -O /usr/local/bin/cloudflared https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-amd64")
    sh("chmod +x /usr/local/bin/cloudflared")

# 5) Write Cinema 1:1 Qwen3-TTS Telugu + IndicF5 + Seed-VC + MuseTalk v1.5 Worker (server.py)
SERVER_CODE = r'''
import os, re, json, uuid, subprocess, threading, shutil, asyncio, gc, urllib.request
from typing import List, Optional
from pathlib import Path
from fastapi import FastAPI, UploadFile, File, Form
from fastapi.responses import FileResponse
import torch, soundfile as sf, numpy as np

app = FastAPI()
JOBS = {}
WORK = Path("/content/voxdub_work")
WORK.mkdir(parents=True, exist_ok=True)
SEED_VC_DIR = Path("/content/seed-vc")
MUSETALK_DIR = Path("/content/MuseTalk")
MUSETALK_VENV = Path("/content/musetalk_venv")
MUSETALK_PY = MUSETALK_VENV / "bin" / "python"
MUSETALK_LOCK = threading.Lock()

INDIC_F5_LANGS = {"te", "hi", "ta", "kn", "ml", "bn", "mr", "gu", "or", "pa", "as"}
EDGE_VOICES = {
    "te": ("te-IN-MohanNeural", "te-IN-ShrutiNeural"),
    "hi": ("hi-IN-MadhurNeural", "hi-IN-SwaraNeural"),
    "ta": ("ta-IN-ValluvarNeural", "ta-IN-PallaviNeural"),
    "kn": ("kn-IN-GaganNeural", "kn-IN-SapnaNeural"),
    "ml": ("ml-IN-MidhunNeural", "ml-IN-SobhanaNeural"),
    "en": ("en-US-GuyNeural", "en-US-JennyNeural"),
    "es": ("es-ES-AlvaroNeural", "es-ES-ElviraNeural"),
    "fr": ("fr-FR-HenriNeural", "fr-FR-DeniseNeural"),
    "ja": ("ja-JP-KeitaNeural", "ja-JP-NanamiNeural"),
}

FEMALE_RE = re.compile(r"\b(female|woman|girl|lady|heroine|mother|mom|sister|daughter|alto|soprano|actress|queen|wife|aunt|kore|aoede|leda|zephyr)\b", re.I)
MALE_RE = re.compile(r"\b(male|man|boy|hero|father|dad|brother|son|baritone|tenor|deep|bass|actor|king|husband|uncle|charon|orus|fenrir|puck|algenib)\b", re.I)

def is_female_speaker(speaker_id: str) -> bool:
    s = speaker_id or ""
    if FEMALE_RE.search(s):
        return True
    if MALE_RE.search(s):
        return False
    return False

def pick_edge_voice(lang_code, speaker_id):
    male_v, female_v = EDGE_VOICES.get(lang_code, EDGE_VOICES["en"])
    return female_v if is_female_speaker(speaker_id) else male_v

def eval_contour(t, shape):
    t = np.clip(t, 0.0, 1.0)
    if shape == "STEADY": return np.zeros_like(t)
    if shape == "EXPONENTIAL": return np.power(t, 2.5)
    if shape == "S_CURVE": return t * t * (3.0 - 2.0 * t)
    if shape == "ATTACK_DROP": return 1.0 - np.power(1.0 - t, 3.0)
    if shape == "RISE_SWELL": return np.power(t, 3.0)
    return t

def build_speaker_refs(dry_vocals_path, segments, job_dir, uploaded_ref_wav: Optional[Path]):
    audio, sr = sf.read(str(dry_vocals_path))
    if audio.ndim > 1:
        audio = audio.mean(axis=1)
    refs = {}
    if uploaded_ref_wav and uploaded_ref_wav.exists() and uploaded_ref_wav.stat().st_size > 1000:
        refs["__uploaded__"] = uploaded_ref_wav
    for seg in segments:
        spk = seg.get("speaker_id", "Speaker 1")
        if spk in refs:
            continue
        s_idx = int((seg["start_ms"] / 1000.0) * sr)
        e_idx = min(int((seg["end_ms"] / 1000.0) * sr), len(audio))
        if e_idx - s_idx >= int(1.8 * sr):
            ref_file = job_dir / f"ref_{len(refs)}.wav"
            sf.write(str(ref_file), audio[s_idx:min(e_idx, s_idx + 10 * sr)], sr)
            refs[spk] = ref_file
    if not refs:
        fallback = job_dir / "ref_default.wav"
        sf.write(str(fallback), audio[:min(len(audio), 10 * sr)], sr)
        refs["default"] = fallback
    return refs

_WHISPER_MODEL = None
_INDIC_F5_MODEL = None
_QWEN_TTS_MODEL = None
_TE2DEV_FN = None

def release_audio_gpu():
    global _WHISPER_MODEL, _INDIC_F5_MODEL, _QWEN_TTS_MODEL
    _WHISPER_MODEL = None
    _INDIC_F5_MODEL = None
    _QWEN_TTS_MODEL = None
    gc.collect()
    if torch.cuda.is_available():
        torch.cuda.empty_cache()

def _fallback_te2dev(text: str) -> str:
    # Safe inline Telugu (U+0C00..0C7F) -> Devanagari (U+0900..097F) mapping with long_eo=False.
    out = []
    for ch in (text or ""):
        cp = ord(ch)
        if cp == 0x0C0E:
            out.append("\u090F")  # ఎ -> ए
        elif cp == 0x0C46:
            out.append("\u0947")  # ె -> े
        elif cp == 0x0C12:
            out.append("\u0913")  # ఒ -> ओ
        elif cp == 0x0C4A:
            out.append("\u094B")  # ొ -> ो
        elif cp == 0x0C31:
            out.append("\u0930")  # ఱ -> र
        elif 0x0C01 <= cp <= 0x0C6F:
            out.append(chr(cp - 0x0300))
        else:
            out.append(ch)
    return "".join(out)

def to_te2dev(text: str) -> str:
    global _TE2DEV_FN
    if _TE2DEV_FN is None:
        try:
            import importlib.util
            from huggingface_hub import hf_hub_download
            te_py = hf_hub_download("viswamaicoe/Qwen3-TTS-12Hz-1.7B-Telugu", "te_script.py")
            spec = importlib.util.spec_from_file_location("te_script", te_py)
            mod = importlib.util.module_from_spec(spec)
            spec.loader.exec_module(mod)
            _TE2DEV_FN = lambda s: mod.te2dev(s, long_eo=False)
        except Exception as e:
            print("te_script.py download skipped (using inline te2dev fallback):", e)
            _TE2DEV_FN = _fallback_te2dev
    try:
        return _TE2DEV_FN(text)
    except Exception:
        return _fallback_te2dev(text)

def try_qwen3_telugu(text: str, ref_wav: Path, out_wav: Path):
    global _QWEN_TTS_MODEL
    try:
        if _QWEN_TTS_MODEL is None:
            from qwen_tts import Qwen3TTSModel
            use_cuda = torch.cuda.is_available()
            dtype = torch.bfloat16 if (use_cuda and torch.cuda.is_bf16_supported()) else (torch.float16 if use_cuda else torch.float32)
            _QWEN_TTS_MODEL = Qwen3TTSModel.from_pretrained(
                "viswamaicoe/Qwen3-TTS-12Hz-1.7B-Telugu",
                device_map="cuda:0" if use_cuda else "cpu",
                dtype=dtype,
            )
        ref_audio, ref_sr = sf.read(str(ref_wav), dtype="float32")
        if ref_audio.ndim > 1:
            ref_audio = ref_audio.mean(axis=1)
        dev_text = to_te2dev(text)
        # CRITICAL for English -> Telugu cross-lingual cloning: x_vector_only_mode=True drops ref_text so English accent does NOT bleed!
        prompt = _QWEN_TTS_MODEL.create_voice_clone_prompt(
            ref_audio=(ref_audio, int(ref_sr)),
            x_vector_only_mode=True,
        )
        gen_fn = getattr(_QWEN_TTS_MODEL, "generate_voice_clone", None) or getattr(_QWEN_TTS_MODEL, "voiced_clone_generate", None)
        if gen_fn is None:
            return False, "qwen_tts missing generate_voice_clone API."
        try:
            wavs, out_sr = gen_fn(text=dev_text, language="Auto", voice_clone_prompt=prompt)
        except TypeError:
            wavs, out_sr = gen_fn(text=dev_text, voice_clone_prompt=prompt)
        if wavs is None or len(wavs) == 0:
            return False, "Qwen3-TTS returned empty audio."
        wav_np = np.asarray(wavs[0], dtype=np.float32)
        if wav_np.ndim > 1:
            wav_np = wav_np.mean(axis=0)
        sf.write(str(out_wav), wav_np, int(out_sr or 24000))
        return True, ""
    except Exception as e:
        msg = f"{type(e).__name__}: {e}"
        print("Qwen3-TTS Telugu unavailable, falling back:", msg)
        return False, msg

def transcribe_ref(ref_wav: Path) -> str:
    global _WHISPER_MODEL
    try:
        import whisper
        if _WHISPER_MODEL is None:
            _WHISPER_MODEL = whisper.load_model("base")
        res = _WHISPER_MODEL.transcribe(str(ref_wav))
        return (res.get("text") or "").strip()
    except Exception as e:
        print("Whisper ref transcript skipped:", e)
        return ""

def try_indic_f5(text: str, ref_wav: Path, ref_text: str, out_wav: Path):
    global _INDIC_F5_MODEL
    try:
        if _INDIC_F5_MODEL is None:
            from transformers import AutoModel
            repo_id = "ai4bharat/IndicF5"
            _INDIC_F5_MODEL = AutoModel.from_pretrained(repo_id, trust_remote_code=True)
            if torch.cuda.is_available():
                _INDIC_F5_MODEL = _INDIC_F5_MODEL.to("cuda")
        audio = _INDIC_F5_MODEL(text, ref_audio_path=str(ref_wav), ref_text=ref_text)
        if isinstance(audio, np.ndarray):
            wav_np = audio.astype(np.float32)
            if np.max(np.abs(wav_np)) > 1.0:
                wav_np = wav_np / 32768.0
            sf.write(str(out_wav), wav_np, 24000)
            return True, ""
        return False, "IndicF5 returned empty audio array."
    except Exception as e:
        msg = f"{type(e).__name__}: {e}"
        print("IndicF5 unavailable, falling back to Seed-VC:", msg)
        return False, msg

def clone_with_seed_vc(src_wav, ref_wav, out_dir, diffusion_steps, f0_cond=False):
    out_dir.mkdir(parents=True, exist_ok=True)
    def _run_vc(use_f0: bool):
        cmd = [
            sys.executable, str(SEED_VC_DIR / "inference.py"),
            "--source", str(Path(src_wav).resolve()),
            "--target", str(Path(ref_wav).resolve()),
            "--output", str(Path(out_dir).resolve()),
            "--diffusion-steps", str(max(10, min(50, int(diffusion_steps)))),
            "--f0-condition", "True" if use_f0 else "False",
            "--length-adjust", "1.0"
        ]
        return subprocess.run(cmd, cwd=str(SEED_VC_DIR), capture_output=True, text=True)
    proc = _run_vc(f0_cond)
    if proc.returncode != 0 and f0_cond:
        print("Seed-VC f0-condition=True failed; retrying speech mode (False)...")
        proc = _run_vc(False)
    if proc.returncode != 0:
        err_tail = "\n".join((proc.stderr or proc.stdout or "").strip().splitlines()[-12:])
        raise RuntimeError(f"Seed-VC failed (exit {proc.returncode}): {err_tail}")
    generated = sorted(out_dir.glob("*.wav"), key=lambda p: p.stat().st_mtime, reverse=True)
    if not generated:
        raise RuntimeError("Seed-VC finished without writing a WAV file.")
    return generated[0]

def apply_word_envelope_and_timber(seg_data, sr, seg, tuning):
    from scipy.signal import butter, lfilter
    curve = seg.get("word_inflections") or []
    prosody = float(tuning.get("prosody_strength", 0.8))
    breath = float(tuning.get("breath_texture", 0.2))
    if curve and len(seg_data) > 200:
        n_words = len(curve)
        t_axis = np.arange(len(seg_data)) / sr
        for w_i, w_obj in enumerate(curve):
            s0 = int((w_i / n_words) * len(seg_data))
            s1 = int(((w_i + 1) / n_words) * len(seg_data))
            if s1 <= s0: continue
            u = eval_contour(np.linspace(0.0, 1.0, s1 - s0), w_obj.get("contour_shape", "STEADY"))
            l0 = float(w_obj.get("loudness", 0.78))
            l1 = float(w_obj.get("end_loudness", l0))
            loud_env = l0 * (1.0 - u) + l1 * u
            seg_data[s0:s1] *= np.clip(1.0 + ((loud_env / 0.80) - 1.0) * 0.52 * prosody, 0.35, 1.55)
            eff0, eff1 = w_obj.get("effect", "NATURAL"), w_obj.get("end_effect", "NATURAL")
            fear_w = (1.0 if eff0 == "FEAR_TREMOR" else 0.0) * (1.0 - u) + (1.0 if eff1 == "FEAR_TREMOR" else 0.0) * u
            if np.any(fear_w > 0.05):
                seg_data[s0:s1] *= 1.0 + 0.13 * fear_w * prosody * np.sin(2 * np.pi * 5.8 * t_axis[s0:s1])
            whisp_w = (1.0 if eff0 == "WHISPER_DROP" else 0.0) * (1.0 - u) + (1.0 if eff1 == "WHISPER_DROP" else 0.0) * u
            if np.any(whisp_w > 0.05):
                rng = np.random.default_rng(w_i + 7)
                air = rng.normal(0, 0.015 * breath, s1 - s0) * whisp_w
                seg_data[s0:s1] = seg_data[s0:s1] * (1.0 - 0.16 * whisp_w) + air
    warmth = float(tuning.get("timbre_warmth", 0.25))
    air = float(tuning.get("air_presence", 0.35))
    if warmth > 0.05:
        b, a = butter(1, 220 / (0.5 * sr), btype="low")
        seg_data = seg_data + warmth * 0.36 * lfilter(b, a, seg_data)
    if air > 0.05:
        b, a = butter(1, 3200 / (0.5 * sr), btype="high")
        seg_data = seg_data + air * 0.22 * lfilter(b, a, seg_data)
    return seg_data.astype(np.float32)

def apply_edge_fade(samples: np.ndarray, sr: int, fade_ms: float = 16.0) -> np.ndarray:
    fade_len = min(int((fade_ms / 1000.0) * sr), len(samples) // 4)
    if fade_len <= 1:
        return samples
    ramp = 0.5 * (1.0 - np.cos(np.pi * np.linspace(0.0, 1.0, fade_len, dtype=np.float32)))
    out = samples.copy()
    out[:fade_len] *= ramp
    out[-fade_len:] *= ramp[::-1]
    return out

def compact_internal_silences(samples: np.ndarray, sr: int, target_samples: int, max_keep_ms: float = 80.0) -> np.ndarray:
    if len(samples) <= target_samples or len(samples) < int(0.3 * sr):
        return samples
    try:
        import librosa
        intervals = librosa.effects.split(samples, top_db=32)
        if len(intervals) <= 1:
            return samples
        max_gap = int((max_keep_ms / 1000.0) * sr)
        pieces = []
        prev_end = intervals[0][0]
        for s_i, e_i in intervals:
            if s_i > prev_end:
                gap_len = min(s_i - prev_end, max_gap)
                if gap_len > 0:
                    pieces.append(samples[prev_end:prev_end + gap_len])
            pieces.append(samples[s_i:e_i])
            prev_end = e_i
        compacted = np.concatenate(pieces).astype(np.float32)
        return compacted if len(compacted) > int(0.2 * sr) else samples
    except Exception as e:
        print("Pause compaction skipped:", e)
        return samples

async def gen_edge_fallback(text, voice, out_mp3):
    import edge_tts
    await edge_tts.Communicate(text, voice).save(str(out_mp3))

def apply_audio_fx_ffmpeg(in_wav: Path, out_wav: Path, fx: dict) -> Path:
    if not fx or not fx.get("enabled", False):
        return in_wav
    filters = []
    if fx.get("nr_enabled", False):
        nr_str = max(0.0, min(1.0, float(fx.get("nr_strength", 0.45))))
        hp_hz = int(65 + nr_str * 45)
        nf_db = int(-42 + nr_str * 18)
        filters.append(f"highpass=f={hp_hz}")
        filters.append(f"afftdn=nf={nf_db}")
    if fx.get("reverb_enabled", False):
        room = max(0.1, min(1.0, float(fx.get("reverb_room", 0.35))))
        wet = max(0.0, min(0.85, float(fx.get("reverb_wet", 0.20))))
        if wet > 0.01:
            d1 = int(28 + room * 52)
            d2 = int(62 + room * 98)
            decay = round(0.18 + room * 0.42, 2)
            filters.append(f"aecho=0.82:{round(min(0.95, 0.4 + wet * 0.5), 2)}:{d1}|{d2}:{decay}|{round(decay * 0.68, 2)}")
    if fx.get("echo_enabled", False):
        delay_ms = max(60, min(750, int(fx.get("echo_delay_ms", 220))))
        fb = max(0.05, min(0.75, float(fx.get("echo_feedback", 0.32))))
        wet = max(0.0, min(0.85, float(fx.get("echo_wet", 0.24))))
        if wet > 0.01:
            filters.append(f"aecho=0.85:{round(min(0.95, 0.4 + wet * 0.55), 2)}:{delay_ms}:{round(fb, 2)}")
    if not filters:
        return in_wav
    try:
        subprocess.run(
            ["ffmpeg", "-y", "-i", str(in_wav), "-af", ",".join(filters), str(out_wav)],
            check=True
        )
        return out_wav
    except Exception as e:
        print("FFmpeg FX rack skipped:", e)
        return in_wav

def count_face_frames(video_path: Path, sample_count: int = 16) -> int:
    try:
        import cv2
        cascade_path = cv2.data.haarcascades + "haarcascade_frontalface_default.xml"
        clf = cv2.CascadeClassifier(cascade_path)
        cap = cv2.VideoCapture(str(video_path))
        total = int(cap.get(cv2.CAP_PROP_FRAME_COUNT) or 0)
        if total <= 0:
            cap.release()
            return 0
        hits = 0
        step = max(1, total // max(1, sample_count))
        for idx in range(0, total, step):
            cap.set(cv2.CAP_PROP_POS_FRAMES, idx)
            ok, frame = cap.read()
            if not ok or frame is None:
                continue
            gray = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY)
            faces = clf.detectMultiScale(gray, scaleFactor=1.15, minNeighbors=4, minSize=(48, 48))
            if len(faces) > 0:
                hits += 1
        cap.release()
        return hits
    except Exception as e:
        print("Face pre-check warning:", e)
        return 1

def ensure_musetalk_installed(job_id: str) -> bool:
    ready_flag = MUSETALK_DIR / ".voxdub_ready_v15"
    if ready_flag.exists() and MUSETALK_PY.exists():
        return True
    with MUSETALK_LOCK:
        if ready_flag.exists() and MUSETALK_PY.exists():
            return True
        try:
            JOBS[job_id].update(
                stage="Installing MuseTalk v1.5 Lip-Sync GPU engine (one-time ~3 min)...",
                progress_percent=84
            )
            if not MUSETALK_DIR.exists():
                subprocess.run(["git", "clone", "-q", "https://github.com/TMElyralab/MuseTalk.git", str(MUSETALK_DIR)], check=True)
            if not MUSETALK_PY.exists():
                subprocess.run(["uv", "venv", "--python", "3.10", str(MUSETALK_VENV)], check=True)

            uv_pip = ["uv", "pip", "install", "--python", str(MUSETALK_PY), "-q"]
            subprocess.run(
                uv_pip + ["torch==2.1.2", "torchvision==0.16.2", "torchaudio==2.1.2", "--index-url", "https://download.pytorch.org/whl/cu121"],
                check=True
            )
            mt_req = MUSETALK_DIR / "requirements.txt"
            mt_safe = MUSETALK_DIR / "requirements-safe.txt"
            skip_mt = re.compile(r"^\s*(torch|torchaudio|torchvision|mmcv|mmdet|mmpose|mmengine)\s*([=<>!~].*)?$", re.I)
            lines = [
                ln for ln in mt_req.read_text(encoding="utf-8").splitlines()
                if ln.strip() and not ln.strip().startswith("#") and not skip_mt.match(ln.strip())
            ]
            mt_safe.write_text("\n".join(lines) + "\n", encoding="utf-8")
            subprocess.run(uv_pip + ["-r", str(mt_safe)], check=False)
            subprocess.run(uv_pip + ["setuptools", "wheel", "huggingface_hub[cli]", "openmim", "pyyaml", "omegaconf"], check=True)
            subprocess.run(uv_pip + ["mmengine>=0.10.3", "mmcv==2.1.0", "-f", "https://download.openmmlab.com/mmcv/dist/cu121/torch2.1.0/index.html"], check=True)
            subprocess.run(uv_pip + ["--no-build-isolation", "mmdet>=3.1.0", "mmpose>=1.1.0"], check=True)
            if (MUSETALK_DIR / "musetalk" / "whisper").exists():
                subprocess.run(uv_pip + ["--no-deps", "-e", str(MUSETALK_DIR / "musetalk" / "whisper")], check=False)

            JOBS[job_id].update(
                stage="Downloading MuseTalk v1.5 lip-sync weights from HuggingFace...",
                progress_percent=87
            )
            models_dir = MUSETALK_DIR / "models"
            for sub in ["musetalkV15", "sd-vae", "whisper", "dwpose", "face-parse-bisent"]:
                (models_dir / sub).mkdir(parents=True, exist_ok=True)

            dl_py = (
                "from huggingface_hub import hf_hub_download\n"
                "import shutil\n"
                "from pathlib import Path\n"
                "m = Path('/content/MuseTalk/models')\n"
                "def pull(repo, fname, dst):\n"
                "    out = m / dst\n"
                "    if out.exists() and out.stat().st_size > 1000: return\n"
                "    p = hf_hub_download(repo_id=repo, filename=fname)\n"
                "    out.parent.mkdir(parents=True, exist_ok=True)\n"
                "    shutil.copyfile(p, out)\n"
                "pull('TMElyralab/MuseTalk', 'musetalkV15/musetalk.json', 'musetalkV15/musetalk.json')\n"
                "pull('TMElyralab/MuseTalk', 'musetalkV15/unet.pth', 'musetalkV15/unet.pth')\n"
                "pull('stabilityai/sd-vae-ft-mse', 'config.json', 'sd-vae/config.json')\n"
                "pull('stabilityai/sd-vae-ft-mse', 'diffusion_pytorch_model.bin', 'sd-vae/diffusion_pytorch_model.bin')\n"
                "pull('openai/whisper-tiny', 'config.json', 'whisper/config.json')\n"
                "pull('openai/whisper-tiny', 'pytorch_model.bin', 'whisper/pytorch_model.bin')\n"
                "pull('openai/whisper-tiny', 'preprocessor_config.json', 'whisper/preprocessor_config.json')\n"
                "pull('yzd-v/DWPose', 'dw-ll_ucoco_384.pth', 'dwpose/dw-ll_ucoco_384.pth')\n"
                "pull('leonelhs/faceparser', '79999_iter.pth', 'face-parse-bisent/79999_iter.pth')\n"
            )
            subprocess.run([str(MUSETALK_PY), "-c", dl_py], check=True)
            resnet_dst = models_dir / "face-parse-bisent" / "resnet18-5c106cde.pth"
            if not resnet_dst.exists():
                urllib.request.urlretrieve("https://download.pytorch.org/models/resnet18-5c106cde.pth", str(resnet_dst))

            ready_flag.write_text("ok", encoding="utf-8")
            return True
        except Exception as e:
            print("MuseTalk setup failed (falling back to audio dub):", e)
            return False

def run_musetalk_lipsync(job_id: str, video_path: Path, dub_vocals_wav: Path, mixed_audio: Path, job_dir: Path, out_mp4: Path) -> bool:
    if count_face_frames(video_path) == 0:
        print("No talking faces detected in sampled frames; skipping MuseTalk lip-sync.")
        return False
    if not ensure_musetalk_installed(job_id):
        return False
    try:
        JOBS[job_id].update(stage="Syncing lips & facial expressions (MuseTalk v1.5 T4)...", progress_percent=91)
        mt_work = job_dir / "musetalk_run"
        mt_work.mkdir(exist_ok=True)
        cfg_yaml = mt_work / "task.yaml"
        res_dir = mt_work / "results"
        res_dir.mkdir(exist_ok=True)
        cfg_yaml.write_text(
            f"task_0:\n  video_path: \"{video_path}\"\n  audio_path: \"{dub_vocals_wav}\"\n  bbox_shift: 0\n",
            encoding="utf-8"
        )
        cmd = [
            str(MUSETALK_PY), "-m", "scripts.inference",
            "--inference_config", str(cfg_yaml),
            "--result_dir", str(res_dir),
            "--unet_model_path", "models/musetalkV15/unet.pth",
            "--unet_config", "models/musetalkV15/musetalk.json",
            "--version", "v15",
            "--use_float16",
            "--batch_size", "4"
        ]
        subprocess.run(cmd, cwd=str(MUSETALK_DIR), check=True)
        generated = sorted(res_dir.rglob("*.mp4"), key=lambda p: p.stat().st_mtime, reverse=True)
        if not generated:
            return False
        synced_video = generated[0]
        subprocess.run([
            "ffmpeg", "-y", "-i", str(synced_video), "-i", str(mixed_audio),
            "-map", "0:v:0", "-map", "1:a:0", "-c:v", "copy", "-shortest", str(out_mp4)
        ], check=True)
        return out_mp4.exists() and out_mp4.stat().st_size > 1000
    except Exception as e:
        print("MuseTalk lip-sync skipped (graceful fallback):", e)
        return False

def run_pipeline(job_id, video_path, target_lang, enable_lip_sync, preserve_bgm, segments, tuning, audio_fx, ref_wav_upload, driver_map, clone_engine="qwen3_telugu_seedvc"):
    job_dir = WORK / job_id
    job_dir.mkdir(exist_ok=True)
    try:
        JOBS[job_id].update(stage="Splitting dry actor vocals & BGM (Demucs)...", progress_percent=16)
        orig_wav = job_dir / "orig.wav"
        subprocess.run(["ffmpeg", "-y", "-i", str(video_path), "-vn", "-ac", "2", "-ar", "44100", str(orig_wav)], check=True)
        subprocess.run(["demucs", "-n", "htdemucs", "--two-stems=vocals", "-o", str(job_dir / "stems"), str(orig_wav)], check=True)

        stem_dir = job_dir / "stems" / "htdemucs" / "orig"
        dry_vocals = stem_dir / "vocals.wav"
        bgm_stem = stem_dir / "no_vocals.wav"

        JOBS[job_id].update(stage="Extracting speaker voice prints...", progress_percent=30)
        speaker_refs = build_speaker_refs(dry_vocals, segments, job_dir, ref_wav_upload)
        need_whisper_ref = (clone_engine != "seedvc_only") and (target_lang in INDIC_F5_LANGS)
        ref_texts = {k: transcribe_ref(v) for k, v in speaker_refs.items()} if need_whisper_ref else {}

        audio_info = sf.info(str(orig_wav))
        sr = 24000
        master_dub = np.zeros(int((audio_info.duration + 0.5) * sr), dtype=np.float32)
        steps = int(tuning.get("diffusion_steps", 28))
        # Seed-VC speech mode MUST use f0_condition=False (True is reserved for singing & heavier checkpoints).
        f0_cond = bool(tuning.get("f0_condition", False))
        warnings = []

        import librosa, pyrubberband as pyrb
        engine_label = {
            "qwen3_telugu_seedvc": "Qwen3-TTS 1.7B Telugu",
            "indicf5_seedvc": "AI4Bharat IndicF5",
            "seedvc_only": "Edge-TTS + Seed-VC",
        }.get(clone_engine, clone_engine)

        for idx, seg in enumerate(segments):
            JOBS[job_id].update(
                stage=f"1:1 Cloning cue {idx + 1}/{len(segments)} ({engine_label})...",
                progress_percent=36 + int((idx / max(len(segments), 1)) * 40)
            )
            spk = seg.get("speaker_id", "Speaker 1")
            ref_file = speaker_refs.get(spk) or speaker_refs.get("__uploaded__") or next(iter(speaker_refs.values()))
            ref_key = spk if spk in speaker_refs else ("__uploaded__" if "__uploaded__" in speaker_refs else next(iter(speaker_refs)))
            driver_name = seg.get("driver_filename") or ""
            adr_driver = driver_map.get(driver_name)

            cloned_wav = None
            if adr_driver and adr_driver.exists():
                vc_out = job_dir / f"vc_adr_{idx}"
                try:
                    cloned_wav = clone_with_seed_vc(adr_driver, ref_file, vc_out, steps, f0_cond)
                except Exception as vc_err:
                    warnings.append(f"Cue {idx + 1} ADR Seed-VC skipped: {vc_err}")
                    print(warnings[-1])
                    cloned_wav = adr_driver
            elif clone_engine == "qwen3_telugu_seedvc" and target_lang == "te":
                qw_out = job_dir / f"qwen3_te_{idx}.wav"
                ok_qw, err_qw = try_qwen3_telugu(seg["dubbed_text"], ref_file, qw_out)
                if ok_qw:
                    cloned_wav = qw_out
                else:
                    if idx == 0 and err_qw:
                        warnings.append(f"Qwen3-TTS skipped ({err_qw[:120]})")
                    f5_out = job_dir / f"indicf5_{idx}.wav"
                    ok_f5, err_f5 = try_indic_f5(seg["dubbed_text"], ref_file, ref_texts.get(ref_key, ""), f5_out)
                    if ok_f5:
                        cloned_wav = f5_out
                    elif idx == 0 and err_f5:
                        warnings.append(f"IndicF5 skipped ({err_f5[:120]})")
            elif clone_engine == "indicf5_seedvc" and target_lang in INDIC_F5_LANGS:
                f5_out = job_dir / f"indicf5_{idx}.wav"
                ok_f5, err_f5 = try_indic_f5(seg["dubbed_text"], ref_file, ref_texts.get(ref_key, ""), f5_out)
                if ok_f5:
                    cloned_wav = f5_out
                elif idx == 0 and err_f5:
                    warnings.append(f"IndicF5 skipped ({err_f5[:120]})")

            if cloned_wav is None:
                base_mp3 = job_dir / f"base_{idx}.mp3"
                base_wav = job_dir / f"base_{idx}.wav"
                asyncio.run(gen_edge_fallback(seg["dubbed_text"], pick_edge_voice(target_lang, spk), base_mp3))
                subprocess.run(["ffmpeg", "-y", "-i", str(base_mp3), "-ar", str(sr), "-ac", "1", str(base_wav)], check=True)
                vc_out = job_dir / f"vc_fb_{idx}"
                try:
                    cloned_wav = clone_with_seed_vc(base_wav, ref_file, vc_out, steps, f0_cond)
                except Exception as vc_err:
                    warnings.append(f"Seed-VC fallback skipped cue {idx + 1}: {str(vc_err)[:140]}")
                    print(warnings[-1])
                    cloned_wav = base_wav

            seg_data, _ = librosa.load(str(cloned_wav), sr=sr, mono=True)
            seg_data = apply_word_envelope_and_timber(seg_data, sr, seg, tuning)

            # Smart Timing & Pause Matching (isochrony):
            # 1) Long Telugu cue (e.g. 13s inside 10s): shrink internal silences first, then gentle micro-stretch <= 1.14x (preserves emotion!).
            # 2) Short Telugu cue (e.g. 7s inside 10s): NEVER slow-motion stretch! Keep 1.0x natural voice + clean silence pad so MuseTalk rests lips.
            win_samples = max(int(((seg["end_ms"] - seg["start_ms"]) / 1000.0) * sr), 1024)
            if len(seg_data) > win_samples * 1.04:
                seg_data = compact_internal_silences(seg_data, sr, win_samples, max_keep_ms=80.0)
                if len(seg_data) > win_samples * 1.03:
                    stretch_rate = min(len(seg_data) / win_samples, 1.14)
                    seg_data = pyrb.time_stretch(seg_data, sr, stretch_rate)

            seg_data = apply_edge_fade(seg_data, sr, fade_ms=16.0)
            start_idx = int((seg["start_ms"] / 1000.0) * sr)
            if idx + 1 < len(segments):
                next_start = int((segments[idx + 1]["start_ms"] / 1000.0) * sr) - int(0.03 * sr)
                max_len = max(int(0.2 * sr), next_start - start_idx)
                if len(seg_data) > max_len:
                    seg_data = apply_edge_fade(seg_data[:max_len], sr, fade_ms=22.0)
            end_idx = min(start_idx + len(seg_data), len(master_dub))
            if end_idx > start_idx:
                master_dub[start_idx:end_idx] += seg_data[:end_idx - start_idx]

        dub_wav = job_dir / "dub_vocals.wav"
        sf.write(str(dub_wav), np.tanh(master_dub * 0.92), sr)

        fx_wav = job_dir / "dub_fx.wav"
        dub_for_mix = apply_audio_fx_ffmpeg(dub_wav, fx_wav, audio_fx)

        JOBS[job_id].update(stage="Adaptive BGM ducking & studio mix...", progress_percent=80)
        mixed_audio = job_dir / "final_mix.m4a"
        if preserve_bgm and bgm_stem.exists():
            ducked = subprocess.run([
                "ffmpeg", "-y", "-i", str(dub_for_mix), "-i", str(bgm_stem),
                "-filter_complex",
                "[1:a]volume=0.58[bgm0];[bgm0][0:a]sidechaincompress=threshold=0.025:ratio=4.5:attack=35:release=260[bgmd];[0:a][bgmd]amix=inputs=2:duration=first:normalize=0",
                "-c:a", "aac", "-b:a", "192k", str(mixed_audio)
            ])
            if ducked.returncode != 0:
                subprocess.run([
                    "ffmpeg", "-y", "-i", str(dub_for_mix), "-i", str(bgm_stem),
                    "-filter_complex", "[1:a]volume=0.45[bgm];[0:a][bgm]amix=inputs=2:duration=first:normalize=0",
                    "-c:a", "aac", "-b:a", "192k", str(mixed_audio)
                ], check=True)
        else:
            subprocess.run(["ffmpeg", "-y", "-i", str(dub_for_mix), "-c:a", "aac", "-b:a", "192k", str(mixed_audio)], check=True)

        final_mp4 = job_dir / "final_dubbed.mp4"
        lip_synced_ok = False
        if enable_lip_sync:
            release_audio_gpu()
            lip_synced_ok = run_musetalk_lipsync(job_id, video_path, dub_for_mix, mixed_audio, job_dir, final_mp4)

        if not lip_synced_ok:
            JOBS[job_id].update(stage="Final lossless video remux...", progress_percent=95)
            subprocess.run([
                "ffmpeg", "-y", "-i", str(video_path), "-i", str(mixed_audio),
                "-map", "0:v:0", "-map", "1:a:0", "-c:v", "copy", "-shortest", str(final_mp4)
            ], check=True)

        done_msg = "Cinema 1:1 Dub + MuseTalk Lip-Sync Ready!" if lip_synced_ok else "Cinema 1:1 Cloned Dub Ready!"
        if warnings:
            done_msg += f" ({len(warnings)} note(s))"
        JOBS[job_id].update(
            status="completed", stage=done_msg, progress_percent=100,
            warnings=warnings[:5],
            result_video_url=f"/api/download/{job_id}"
        )
    except Exception as e:
        import traceback
        tb = traceback.format_exc().splitlines()[-6:]
        JOBS[job_id].update(status="failed", error_message=f"{e}\n" + " | ".join(tb))

@app.get("/health")
def health():
    gpu = torch.cuda.get_device_name(0) if torch.cuda.is_available() else "CPU"
    return {
        "status": "ok",
        "gpu": gpu,
        "models": ["Demucs", "Qwen3-TTS 1.7B Telugu", "IndicF5 Native Telugu", "Seed-VC ADR Clone", "MuseTalk v1.5 Lip-Sync"]
    }

@app.post("/api/dub")
async def submit_dub(
    video: UploadFile = File(...),
    target_language: str = Form("te"),
    enable_lip_sync: bool = Form(True),
    preserve_bgm: bool = Form(True),
    segments_json: str = Form("[]"),
    neural_tuning_json: str = Form("{}"),
    clone_engine: str = Form("qwen3_telugu_seedvc"),
    audio_fx_json: str = Form("{}"),
    reference_wav: Optional[UploadFile] = File(None),
    driver_files: Optional[List[UploadFile]] = File(None)
):
    job_id = uuid.uuid4().hex[:10]
    job_dir = WORK / job_id
    job_dir.mkdir(exist_ok=True)
    in_video = job_dir / "input.mp4"
    with open(in_video, "wb") as f:
        shutil.copyfileobj(video.file, f)
    ref_path = None
    if reference_wav is not None:
        ref_path = job_dir / "uploaded_ref.wav"
        with open(ref_path, "wb") as f:
            shutil.copyfileobj(reference_wav.file, f)
    driver_map = {}
    if driver_files:
        for df in driver_files:
            out_df = job_dir / (df.filename or f"drv_{uuid.uuid4().hex[:6]}.wav")
            with open(out_df, "wb") as f:
                shutil.copyfileobj(df.file, f)
            driver_map[out_df.name] = out_df
    segments = json.loads(segments_json)
    tuning = json.loads(neural_tuning_json or "{}")
    audio_fx = json.loads(audio_fx_json or "{}")
    JOBS[job_id] = {"job_id": job_id, "status": "running", "stage": f"Queued on GPU ({clone_engine} + MuseTalk)...", "progress_percent": 10}
    threading.Thread(
        target=run_pipeline,
        args=(job_id, in_video, target_language, enable_lip_sync, preserve_bgm, segments, tuning, audio_fx, ref_path, driver_map, clone_engine),
        daemon=True
    ).start()
    return {"job_id": job_id}

@app.get("/api/jobs/{job_id}")
def job_status(job_id: str):
    return JOBS.get(job_id, {"job_id": job_id, "status": "failed", "error_message": "Unknown job"})

@app.get("/api/download/{job_id}")
def download(job_id: str):
    return FileResponse(str(WORK / job_id / "final_dubbed.mp4"), media_type="video/mp4")
'''

Path("/content/server.py").write_text(SERVER_CODE, encoding="utf-8")
print("Wrote /content/server.py successfully!")

# 6) Start FastAPI worker + Cloudflare tunnel in background & print URL cleanly (NO infinite hang!)
import urllib.request

os.system("pkill -f 'uvicorn server:app' || true")
os.system("pkill -f 'cloudflared tunnel' || true")
time.sleep(1)
os.chdir("/content")

uvicorn_log_path = Path("/content/uvicorn.log")
cf_log_path = Path("/content/cloudflared.log")
url_out_path = Path("/content/voxdub_tunnel_url.txt")

with open(uvicorn_log_path, "w", encoding="utf-8") as u_log:
    subprocess.Popen(
        [sys.executable, "-m", "uvicorn", "server:app", "--host", "0.0.0.0", "--port", "8000"],
        stdout=u_log,
        stderr=subprocess.STDOUT,
        start_new_session=True,
    )

print("Waiting for VoxDub FastAPI worker on port 8000...", flush=True)
server_ok = False
for _ in range(25):
    try:
        with urllib.request.urlopen("http://127.0.0.1:8000/health", timeout=2) as resp:
            if resp.status == 200:
                print("FastAPI worker ONLINE:", resp.read().decode("utf-8"), flush=True)
                server_ok = True
                break
    except Exception:
        time.sleep(1)

if not server_ok:
    print("ERROR: FastAPI worker did not start. Last uvicorn log lines:", flush=True)
    if uvicorn_log_path.exists():
        lines = uvicorn_log_path.read_text(encoding="utf-8", errors="replace").splitlines()
        print("\n".join(lines[-40:]), flush=True)
    raise RuntimeError("uvicorn failed to boot — check log above.")

with open(cf_log_path, "w", encoding="utf-8") as cf_log:
    subprocess.Popen(
        ["/usr/local/bin/cloudflared", "tunnel", "--url", "http://localhost:8000", "--no-autoupdate"],
        stdout=cf_log,
        stderr=subprocess.STDOUT,
        start_new_session=True,
    )

print("Opening free HTTPS Cloudflare tunnel (takes ~5-15s)...", flush=True)
tunnel_re = re.compile(r"https://[a-zA-Z0-9-]+\.trycloudflare\.com")
tunnel_url = None
for _ in range(45):
    if cf_log_path.exists():
        txt = cf_log_path.read_text(encoding="utf-8", errors="replace")
        m = tunnel_re.search(txt)
        if m:
            tunnel_url = m.group(0)
            break
    time.sleep(1)

if tunnel_url:
    url_out_path.write_text(tunnel_url, encoding="utf-8")
    print("=" * 64, flush=True)
    print("COPY THIS URL INTO VOXDUB (NOT the colab.research.google.com link!):", flush=True)
    print(tunnel_url, flush=True)
    print("=" * 64, flush=True)
    print("GPU worker + tunnel are running in the background.", flush=True)
    print("This cell is DONE! Switch back to VoxDub and tap Paste & Connect.", flush=True)
else:
    print("WARN: Tunnel URL not detected within 45s. Last cloudflared log lines:", flush=True)
    if cf_log_path.exists():
        lines = cf_log_path.read_text(encoding="utf-8", errors="replace").splitlines()
        print("\n".join(lines[-40:]), flush=True)
    """.trimIndent()
}
