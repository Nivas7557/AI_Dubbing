package com.example.colab

object ColabScriptProvider {
    val colabNotebookCellScript: String = """
# ============================================================
# VoxDub OTT-Style Free Colab GPU Worker (T4 / L4 - Zero Cost)
# Pipeline: Demucs (Clean BGM/Song Split) -> Multi-Speaker
# Voice Bank -> F5-TTS Zero-Shot Clone -> Lossless Remux (-c:v copy)
# Zero ShrutiNeural robotic TTS & Zero Wav2Lip face blur!
# ============================================================
# Cell 1: Install dependencies & cloudflared tunnel
!pip install -q fastapi uvicorn python-multipart demucs f5-tts soundfile librosa pyrubberband
!wget -q -O /usr/local/bin/cloudflared https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-amd64
!chmod +x /usr/local/bin/cloudflared

# Cell 2: Write OTT Multi-Speaker Dubbing Worker (server.py)
%%writefile server.py
import os, json, uuid, subprocess, threading, shutil
from pathlib import Path
from fastapi import FastAPI, UploadFile, File, Form
from fastapi.responses import FileResponse
import torch, soundfile as sf, numpy as np

app = FastAPI()
JOBS = {}
WORK = Path("/content/voxdub_work")
WORK.mkdir(exist_ok=True)

def build_speaker_refs(dry_vocals_path, segments, job_dir):
    # Extract clean per-speaker reference clips directly from Demucs dry vocals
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
        if e_idx - s_idx >= int(1.8 * sr):
            ref_file = job_dir / f"ref_{spk.replace(' ', '_')}.wav"
            sf.write(str(ref_file), audio[s_idx:min(e_idx, s_idx + 8 * sr)], sr)
            refs[spk] = ref_file
    if not refs:
        fallback = job_dir / "ref_default.wav"
        sf.write(str(fallback), audio[:min(len(audio), 8 * sr)], sr)
        refs["default"] = fallback
    return refs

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

        JOBS[job_id].update(stage="Building multi-speaker voice bank...", progress_percent=38)
        speaker_refs = build_speaker_refs(dry_vocals, segments, job_dir)

        JOBS[job_id].update(stage="Cloning OTT voices & preserving emotion timing...", progress_percent=52)
        audio_info = sf.info(str(orig_wav))
        sr = 24000
        master_dub = np.zeros(int((audio_info.duration + 0.5) * sr), dtype=np.float32)

        from f5_tts.api import F5TTS
        import pyrubberband as pyrb
        tts_model = F5TTS()

        for idx, seg in enumerate(segments):
            spk = seg.get("speaker_id", "Speaker 1")
            ref_file = speaker_refs.get(spk) or next(iter(speaker_refs.values()))
            seg_wav = job_dir / f"seg_{idx}.wav"
            tts_model.infer(ref_file=str(ref_file), ref_text="", gen_text=seg["dubbed_text"], file_wave=str(seg_wav))
            seg_data, seg_sr = sf.read(str(seg_wav))
            if seg_data.ndim > 1:
                seg_data = seg_data.mean(axis=1)
            win_samples = max(int(((seg["end_ms"] - seg["start_ms"]) / 1000.0) * sr), 1024)
            if len(seg_data) > win_samples:
                rate = len(seg_data) / win_samples
                seg_data = pyrb.time_stretch(seg_data, sr, min(rate, 1.32))[:win_samples]
            start_idx = int((seg["start_ms"] / 1000.0) * sr)
            end_idx = min(start_idx + len(seg_data), len(master_dub))
            master_dub[start_idx:end_idx] += seg_data[:end_idx - start_idx]

        dub_wav = job_dir / "dub_vocals.wav"
        sf.write(str(dub_wav), np.tanh(master_dub), sr)

        JOBS[job_id].update(stage="Mixing OTT audio & lossless video remux...", progress_percent=82)
        mixed_audio = job_dir / "final_mix.m4a"
        if preserve_bgm and bgm_stem.exists():
            subprocess.run([
                "ffmpeg", "-y", "-i", str(dub_wav), "-i", str(bgm_stem),
                "-filter_complex", "[1:a]volume=0.45[bgm];[0:a][bgm]amix=inputs=2:duration=first:normalize=0",
                "-c:a", "aac", "-b:a", "192k", str(mixed_audio)
            ], check=True)
        else:
            subprocess.run(["ffmpeg", "-y", "-i", str(dub_wav), "-c:a", "aac", "-b:a", "192k", str(mixed_audio)], check=True)

        # Lossless -c:v copy: 100% original video clarity, zero blur, zero repeated frames
        final_mp4 = job_dir / "final_dubbed.mp4"
        subprocess.run([
            "ffmpeg", "-y", "-i", str(video_path), "-i", str(mixed_audio),
            "-map", "0:v:0", "-map", "1:a:0", "-c:v", "copy", "-shortest", str(final_mp4)
        ], check=True)

        JOBS[job_id].update(
            status="completed", stage="OTT Dub Ready!", progress_percent=100,
            result_video_url=f"/api/download/{job_id}"
        )
    except Exception as e:
        JOBS[job_id].update(status="failed", error_message=str(e))

@app.get("/health")
def health():
    gpu = torch.cuda.get_device_name(0) if torch.cuda.is_available() else "CPU"
    return {"status": "ok", "gpu": gpu, "models": ["Demucs", "Multi-Speaker F5-TTS", "OTT Lossless Remux"]}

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
