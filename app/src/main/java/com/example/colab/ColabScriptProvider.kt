package com.example.colab

object ColabScriptProvider {
    val colabNotebookCellScript: String = """
# ============================================================
# VoxDub OTT-Style Free Colab GPU Worker (T4 / L4 - Zero Cost)
# Pipeline: Demucs (Dry Actor Vocals + Clean BGM) -> Per-Word
# Pitch/Loudness Inflection Edge-TTS -> Seed-VC Neural Clone
# (Custom Diffusion Steps + F0 Contour Lock) -> Timber Polish
# ============================================================
# Cell 1: Install dependencies, Seed-VC & cloudflared tunnel
!pip install -q fastapi uvicorn python-multipart demucs edge-tts soundfile librosa pyrubberband scipy
!git clone -q https://github.com/Plachtaa/seed-vc /content/seed-vc
!pip install -q -r /content/seed-vc/requirements.txt
!wget -q -O /usr/local/bin/cloudflared https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-amd64
!chmod +x /usr/local/bin/cloudflared

# Cell 2: Write OTT Multi-Speaker Word-Inflection & Clone Worker (server.py)
%%writefile server.py
import os, json, uuid, subprocess, threading, shutil, asyncio
from pathlib import Path
from fastapi import FastAPI, UploadFile, File, Form
from fastapi.responses import FileResponse
import torch, soundfile as sf, numpy as np
import edge_tts

app = FastAPI()
JOBS = {}
WORK = Path("/content/voxdub_work")
WORK.mkdir(exist_ok=True)
SEED_VC_DIR = Path("/content/seed-vc")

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

def pick_edge_voice(lang_code, speaker_id):
    male_v, female_v = EDGE_VOICES.get(lang_code, EDGE_VOICES["en"])
    low = (speaker_id or "").lower()
    if any(k in low for k in ["female", "woman", "girl", "heroine", "mother", "lady", "2"]):
        return female_v
    return male_v

def eval_contour(t, shape):
    t = np.clip(t, 0.0, 1.0)
    if shape == "STEADY":
        return np.zeros_like(t)
    if shape == "EXPONENTIAL":
        return np.power(t, 2.5)
    if shape == "S_CURVE":
        return t * t * (3.0 - 2.0 * t)
    if shape == "ATTACK_DROP":
        return 1.0 - np.power(1.0 - t, 3.0)
    if shape == "RISE_SWELL":
        return np.power(t, 3.0)
    return t

def word_prosody(word_obj, seg, prosody_strength):
    base_rate = float(seg.get("speaking_rate", 1.0))
    s_spd = float(word_obj.get("start_speed", base_rate))
    e_spd = float(word_obj.get("end_speed", s_spd))
    avg_rate = 0.5 * (s_spd + e_spd)
    effect = word_obj.get("effect", "NATURAL")
    if effect in ("SLOW_HEAVY", "WHISPER_DROP"):
        avg_rate = min(avg_rate, 0.85)
    elif effect == "LOUD_PEAK":
        avg_rate = max(avg_rate, 1.06)
    rate_pct = max(-38, min(38, int(round((avg_rate - 1.0) * 100))))
    p0 = float(word_obj.get("pitch", seg.get("pitch_scale", 1.0)))
    p1 = float(word_obj.get("end_pitch", p0))
    pitch_hz = max(-28, min(32, int(round(((0.5 * (p0 + p1)) - 1.0) * 42 * prosody_strength))))
    l0 = float(word_obj.get("loudness", seg.get("energy_level", 0.75)))
    l1 = float(word_obj.get("end_loudness", l0))
    vol_pct = max(-35, min(35, int(round(((0.5 * (l0 + l1)) - 0.75) * 80 * prosody_strength))))
    return f"{rate_pct:+d}%", f"{pitch_hz:+d}Hz", f"{vol_pct:+d}%"

async def gen_edge_phrase(text, voice, rate, pitch, volume, out_mp3):
    comm = edge_tts.Communicate(text, voice, rate=rate, pitch=pitch, volume=volume)
    await comm.save(str(out_mp3))

def build_speaker_refs(dry_vocals_path, segments, job_dir):
    audio, sr = sf.read(str(dry_vocals_path))
    if audio.ndim > 1:
        audio = audio.mean(axis=1)
    refs = {}
    for seg in segments:
        spk = seg.get("speaker_id", "Speaker 1")
        if spk in refs:
            continue
        s_idx = int((seg["start_ms"] / 1000.0) * sr)
        e_idx = min(int((seg["end_ms"] / 1000.0) * sr), len(audio))
        if e_idx - s_idx >= int(1.5 * sr):
            ref_file = job_dir / f"ref_{len(refs)}.wav"
            sf.write(str(ref_file), audio[s_idx:min(e_idx, s_idx + 10 * sr)], sr)
            refs[spk] = ref_file
    if not refs:
        fallback = job_dir / "ref_default.wav"
        sf.write(str(fallback), audio[:min(len(audio), 10 * sr)], sr)
        refs["default"] = fallback
    return refs, audio, sr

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
            if s1 <= s0:
                continue
            shape = w_obj.get("contour_shape", "STEADY")
            u = eval_contour(np.linspace(0.0, 1.0, s1 - s0), shape)
            l0 = float(w_obj.get("loudness", 0.78))
            l1 = float(w_obj.get("end_loudness", l0))
            loud_env = l0 * (1.0 - u) + l1 * u
            gain_curve = np.clip(1.0 + ((loud_env / 0.80) - 1.0) * 0.58 * prosody, 0.32, 1.62)
            seg_data[s0:s1] *= gain_curve

            eff0 = w_obj.get("effect", "NATURAL")
            eff1 = w_obj.get("end_effect", eff0)
            fear_w = (1.0 if eff0 == "FEAR_TREMOR" else 0.0) * (1.0 - u) + (1.0 if eff1 == "FEAR_TREMOR" else 0.0) * u
            if np.any(fear_w > 0.05):
                seg_data[s0:s1] *= 1.0 + 0.13 * fear_w * prosody * np.sin(2 * np.pi * 5.8 * t_axis[s0:s1])
            whisp_w = (1.0 if eff0 == "WHISPER_DROP" else 0.0) * (1.0 - u) + (1.0 if eff1 == "WHISPER_DROP" else 0.0) * u
            if np.any(whisp_w > 0.05):
                rng = np.random.default_rng(w_i + 7)
                air = rng.normal(0, 0.016 * breath, s1 - s0) * whisp_w
                seg_data[s0:s1] = seg_data[s0:s1] * (1.0 - 0.18 * whisp_w) + air

    warmth = float(tuning.get("timbre_warmth", 0.25))
    air = float(tuning.get("air_presence", 0.35))
    if warmth > 0.05:
        b, a = butter(1, 220 / (0.5 * sr), btype="low")
        seg_data = seg_data + warmth * 0.40 * lfilter(b, a, seg_data)
    if air > 0.05:
        b, a = butter(1, 3200 / (0.5 * sr), btype="high")
        seg_data = seg_data + air * 0.25 * lfilter(b, a, seg_data)
    return seg_data.astype(np.float32)

def clone_with_seed_vc(src_wav, ref_wav, out_dir, diffusion_steps, f0_cond):
    subprocess.run([
        "python", str(SEED_VC_DIR / "inference.py"),
        "--source", str(src_wav),
        "--target", str(ref_wav),
        "--output", str(out_dir),
        "--diffusion-steps", str(int(diffusion_steps)),
        "--f0-condition", "True" if f0_cond else "False",
        "--length-adjust", "1.0"
    ], check=True)
    generated = sorted(out_dir.glob("*.wav"), key=lambda p: p.stat().st_mtime, reverse=True)
    return generated[0]

def run_pipeline(job_id, video_path, target_lang, enable_lip_sync, preserve_bgm, segments, tuning):
    job_dir = WORK / job_id
    job_dir.mkdir(exist_ok=True)
    try:
        JOBS[job_id].update(stage="Splitting dry actor vocals & BGM (Demucs)...", progress_percent=18)
        orig_wav = job_dir / "orig.wav"
        subprocess.run(["ffmpeg", "-y", "-i", str(video_path), "-vn", "-ac", "2", "-ar", "44100", str(orig_wav)], check=True)
        subprocess.run(["demucs", "-n", "htdemucs", "--two-stems=vocals", "-o", str(job_dir / "stems"), str(orig_wav)], check=True)

        stem_dir = job_dir / "stems" / "htdemucs" / "orig"
        dry_vocals = stem_dir / "vocals.wav"
        bgm_stem = stem_dir / "no_vocals.wav"

        JOBS[job_id].update(stage="Extracting speaker starting voice prints...", progress_percent=35)
        speaker_refs, dry_audio, dry_sr = build_speaker_refs(dry_vocals, segments, job_dir)

        JOBS[job_id].update(stage="Cloning voice timber & word inflection curves (Seed-VC)...", progress_percent=50)
        audio_info = sf.info(str(orig_wav))
        sr = 24000
        master_dub = np.zeros(int((audio_info.duration + 0.5) * sr), dtype=np.float32)
        steps = int(tuning.get("diffusion_steps", 32))
        f0_cond = bool(tuning.get("f0_condition", True))
        prosody = float(tuning.get("prosody_strength", 0.8))

        import librosa, pyrubberband as pyrb
        for idx, seg in enumerate(segments):
            spk = seg.get("speaker_id", "Speaker 1")
            ref_file = speaker_refs.get(spk) or next(iter(speaker_refs.values()))
            voice = pick_edge_voice(target_lang, spk)
            word_curve = seg.get("word_inflections") or []

            base_wav = job_dir / f"base_{idx}.wav"
            if word_curve:
                # Render grouped word inflection chunks seamlessly with Edge-TTS
                phrase_parts = []
                for w_idx, w_obj in enumerate(word_curve):
                    part_mp3 = job_dir / f"w_{idx}_{w_idx}.mp3"
                    part_wav = job_dir / f"w_{idx}_{w_idx}.wav"
                    r, p, v = word_prosody(w_obj, seg, prosody)
                    asyncio.run(gen_edge_phrase(w_obj.get("word", ""), voice, r, p, v, part_mp3))
                    subprocess.run(["ffmpeg", "-y", "-i", str(part_mp3), "-ar", str(sr), "-ac", "1", str(part_wav)], check=True)
                    w_data, _ = librosa.load(str(part_wav), sr=sr, mono=True)
                    w_trimmed, _ = librosa.effects.trim(w_data, top_db=28)
                    phrase_parts.append(w_trimmed)
                    phrase_parts.append(np.zeros(int(sr * 0.04), dtype=np.float32))
                sf.write(str(base_wav), np.concatenate(phrase_parts), sr)
            else:
                base_mp3 = job_dir / f"base_{idx}.mp3"
                r, p, v = word_prosody({}, seg, prosody)
                asyncio.run(gen_edge_phrase(seg["dubbed_text"], voice, r, p, v, base_mp3))
                subprocess.run(["ffmpeg", "-y", "-i", str(base_mp3), "-ar", str(sr), "-ac", "1", str(base_wav)], check=True)

            vc_out = job_dir / f"vc_{idx}"
            vc_out.mkdir(exist_ok=True)
            cloned_wav = clone_with_seed_vc(base_wav, ref_file, vc_out, steps, f0_cond)
            seg_data, _ = librosa.load(str(cloned_wav), sr=sr, mono=True)
            seg_data = apply_word_envelope_and_timber(seg_data, sr, seg, tuning)

            win_samples = max(int(((seg["end_ms"] - seg["start_ms"]) / 1000.0) * sr), 1024)
            if len(seg_data) > win_samples * 1.1:
                stretch_rate = min(len(seg_data) / win_samples, 1.28)
                seg_data = pyrb.time_stretch(seg_data, sr, stretch_rate)[:win_samples]

            start_idx = int((seg["start_ms"] / 1000.0) * sr)
            end_idx = min(start_idx + len(seg_data), len(master_dub))
            master_dub[start_idx:end_idx] += seg_data[:end_idx - start_idx]

        dub_wav = job_dir / "dub_vocals.wav"
        sf.write(str(dub_wav), np.tanh(master_dub * 0.92), sr)

        JOBS[job_id].update(stage="Mixing OTT audio & lossless video remux...", progress_percent=85)
        mixed_audio = job_dir / "final_mix.m4a"
        if preserve_bgm and bgm_stem.exists():
            subprocess.run([
                "ffmpeg", "-y", "-i", str(dub_wav), "-i", str(bgm_stem),
                "-filter_complex", "[1:a]volume=0.45[bgm];[0:a][bgm]amix=inputs=2:duration=first:normalize=0",
                "-c:a", "aac", "-b:a", "192k", str(mixed_audio)
            ], check=True)
        else:
            subprocess.run(["ffmpeg", "-y", "-i", str(dub_wav), "-c:a", "aac", "-b:a", "192k", str(mixed_audio)], check=True)

        final_mp4 = job_dir / "final_dubbed.mp4"
        subprocess.run([
            "ffmpeg", "-y", "-i", str(video_path), "-i", str(mixed_audio),
            "-map", "0:v:0", "-map", "1:a:0", "-c:v", "copy", "-shortest", str(final_mp4)
        ], check=True)

        JOBS[job_id].update(
            status="completed", stage="OTT Cloned Dub Ready!", progress_percent=100,
            result_video_url=f"/api/download/{job_id}"
        )
    except Exception as e:
        JOBS[job_id].update(status="failed", error_message=str(e))

@app.get("/health")
def health():
    gpu = torch.cuda.get_device_name(0) if torch.cuda.is_available() else "CPU"
    return {"status": "ok", "gpu": gpu, "models": ["Demucs", "Word-Inflection Prosody", "Seed-VC F0 Clone", "Lossless Remux"]}

@app.post("/api/dub")
async def submit_dub(
    video: UploadFile = File(...),
    target_language: str = Form("en"),
    enable_lip_sync: bool = Form(True),
    preserve_bgm: bool = Form(True),
    segments_json: str = Form("[]"),
    neural_tuning_json: str = Form("{}")
):
    job_id = uuid.uuid4().hex[:10]
    job_dir = WORK / job_id
    job_dir.mkdir(exist_ok=True)
    in_video = job_dir / "input.mp4"
    with open(in_video, "wb") as f:
        shutil.copyfileobj(video.file, f)
    segments = json.loads(segments_json)
    tuning = json.loads(neural_tuning_json or "{}")
    JOBS[job_id] = {"job_id": job_id, "status": "running", "stage": "Queued on GPU...", "progress_percent": 10}
    threading.Thread(
        target=run_pipeline,
        args=(job_id, in_video, target_language, enable_lip_sync, preserve_bgm, segments, tuning),
        daemon=True
    ).start()
    return {"job_id": job_id}

@app.get("/api/jobs/{job_id}")
def job_status(job_id: str):
    return JOBS.get(job_id, {"job_id": job_id, "status": "failed", "error_message": "Unknown job"})

@app.get("/api/download/{job_id}")
def download(job_id: str):
    return FileResponse(str(WORK / job_id / "final_dubbed.mp4"), media_type="video/mp4")

# Cell 3: Start FastAPI + Print your free HTTPS Tunnel URL to paste in VoxDub App
!uvicorn server:app --host 0.0.0.0 --port 8000 &
!cloudflared tunnel --url http://localhost:8000
    """.trimIndent()
}
