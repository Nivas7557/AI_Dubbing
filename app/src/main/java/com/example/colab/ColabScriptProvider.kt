package com.example.colab

object ColabScriptProvider {
    val colabNotebookCellScript: String = """
# ============================================================
# VoxDub OTT-Style Free Colab GPU Worker (T4 / L4 - Zero Cost)
# Pipeline: Demucs (Clean BGM/Song Split) -> Edge-TTS Native Speech
# -> Seed-VC Zero-Shot Original Voice Clone (All Languages!) -> Lossless Remux (-c:v copy)
# ============================================================
# Cell 1: Install dependencies, Seed-VC & cloudflared tunnel
!pip install -q fastapi uvicorn python-multipart demucs edge-tts soundfile librosa pyrubberband
!git clone -q https://github.com/Plachtaa/seed-vc /content/seed-vc
!pip install -q -r /content/seed-vc/requirements.txt
!wget -q -O /usr/local/bin/cloudflared https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-amd64
!chmod +x /usr/local/bin/cloudflared

# Cell 2: Write OTT Multi-Speaker Voice-Clone Worker (server.py)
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

async def gen_edge_tts(text, voice, out_mp3):
    comm = edge_tts.Communicate(text, voice)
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
    return refs

def clone_with_seed_vc(src_wav, ref_wav, out_dir):
    subprocess.run([
        "python", str(SEED_VC_DIR / "inference.py"),
        "--source", str(src_wav),
        "--target", str(ref_wav),
        "--output", str(out_dir),
        "--diffusion-steps", "25",
        "--length-adjust", "1.0"
    ], check=True)
    generated = sorted(out_dir.glob("*.wav"), key=lambda p: p.stat().st_mtime, reverse=True)
    return generated[0]

def run_pipeline(job_id, video_path, target_lang, enable_lip_sync, preserve_bgm, segments):
    job_dir = WORK / job_id
    job_dir.mkdir(exist_ok=True)
    try:
        JOBS[job_id].update(stage="Splitting dialogue & original BGM (Demucs)...", progress_percent=20)
        orig_wav = job_dir / "orig.wav"
        subprocess.run(["ffmpeg", "-y", "-i", str(video_path), "-vn", "-ac", "2", "-ar", "44100", str(orig_wav)], check=True)
        subprocess.run(["demucs", "-n", "htdemucs", "--two-stems=vocals", "-o", str(job_dir / "stems"), str(orig_wav)], check=True)

        stem_dir = job_dir / "stems" / "htdemucs" / "orig"
        dry_vocals = stem_dir / "vocals.wav"
        bgm_stem = stem_dir / "no_vocals.wav"

        JOBS[job_id].update(stage="Building original speaker voice prints...", progress_percent=38)
        speaker_refs = build_speaker_refs(dry_vocals, segments, job_dir)

        JOBS[job_id].update(stage="Cloning original actor voice (Seed-VC)...", progress_percent=52)
        audio_info = sf.info(str(orig_wav))
        sr = 24000
        master_dub = np.zeros(int((audio_info.duration + 0.5) * sr), dtype=np.float32)

        import librosa, pyrubberband as pyrb
        for idx, seg in enumerate(segments):
            spk = seg.get("speaker_id", "Speaker 1")
            ref_file = speaker_refs.get(spk) or next(iter(speaker_refs.values()))
            base_mp3 = job_dir / f"base_{idx}.mp3"
            base_wav = job_dir / f"base_{idx}.wav"
            vc_out = job_dir / f"vc_{idx}"
            vc_out.mkdir(exist_ok=True)

            voice = pick_edge_voice(target_lang, spk)
            asyncio.run(gen_edge_tts(seg["dubbed_text"], voice, base_mp3))
            subprocess.run(["ffmpeg", "-y", "-i", str(base_mp3), "-ar", str(sr), "-ac", "1", str(base_wav)], check=True)

            cloned_wav = clone_with_seed_vc(base_wav, ref_file, vc_out)
            seg_data, seg_sr = librosa.load(str(cloned_wav), sr=sr, mono=True)
            win_samples = max(int(((seg["end_ms"] - seg["start_ms"]) / 1000.0) * sr), 1024)
            if len(seg_data) > win_samples * 1.1:
                rate = min(len(seg_data) / win_samples, 1.28)
                seg_data = pyrb.time_stretch(seg_data, sr, rate)[:win_samples]
            start_idx = int((seg["start_ms"] / 1000.0) * sr)
            end_idx = min(start_idx + len(seg_data), len(master_dub))
            master_dub[start_idx:end_idx] += seg_data[:end_idx - start_idx]

        dub_wav = job_dir / "dub_vocals.wav"
        sf.write(str(dub_wav), np.tanh(master_dub * 0.95), sr)

        JOBS[job_id].update(stage="Mixing OTT audio & lossless video remux...", progress_percent=84)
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
    return {"status": "ok", "gpu": gpu, "models": ["Demucs", "Edge-TTS", "Seed-VC Clone", "Lossless Remux"]}

@app.post("/api/dub")
async def submit_dub(
    video: UploadFile = File(...),
    target_language: str = Form("en"),
    enable_lip_sync: bool = Form(True),
    preserve_bgm: bool = Form(True),
    segments_json: str = Form("[]")
):
    job_id = uuid.uuid4().hex[:10]
    job_dir = WORK / job_id
    job_dir.mkdir(exist_ok=True)
    in_video = job_dir / "input.mp4"
    with open(in_video, "wb") as f:
        shutil.copyfileobj(video.file, f)
    segments = json.loads(segments_json)
    JOBS[job_id] = {"job_id": job_id, "status": "running", "stage": "Queued on GPU...", "progress_percent": 10}
    threading.Thread(
        target=run_pipeline,
        args=(job_id, in_video, target_language, enable_lip_sync, preserve_bgm, segments),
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
