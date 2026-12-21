"""Speech synthesis for tests with Windows SAPI (System.Speech) via PowerShell."""
import json
import subprocess
import wave
from pathlib import Path

import numpy as np

PS_SCRIPT = r"""
param([string]$JobsPath)
Add-Type -AssemblyName System.Speech
$fmt = New-Object System.Speech.AudioFormat.SpeechAudioFormatInfo(16000, [System.Speech.AudioFormat.AudioBitsPerSample]::Sixteen, [System.Speech.AudioFormat.AudioChannel]::Mono)
$jobs = Get-Content -Raw -Path $JobsPath | ConvertFrom-Json
foreach ($job in $jobs) {
  $s = New-Object System.Speech.Synthesis.SpeechSynthesizer
  $s.SelectVoice($job.voice)
  $s.SetOutputToWaveFile($job.out, $fmt)
  $s.Speak($job.text)
  $s.Dispose()
}
"""


def installed_voices() -> list[str]:
    cmd = ("Add-Type -AssemblyName System.Speech; (New-Object System.Speech.Synthesis.SpeechSynthesizer)"
           ".GetInstalledVoices() | Where-Object { $_.Enabled } | ForEach-Object { $_.VoiceInfo.Name }")
    out = subprocess.run(["powershell", "-NoProfile", "-Command", cmd], capture_output=True, text=True, check=True)
    return [line.strip() for line in out.stdout.splitlines() if line.strip()]


def synthesize(jobs: list[tuple[str, str]], work_dir: Path) -> list[np.ndarray]:
    """jobs: (voice name, text). Returns 16 kHz mono float32 arrays in the same order."""
    work_dir.mkdir(parents=True, exist_ok=True)
    spec = [{"voice": v, "text": t, "out": str(work_dir / f"{i}.wav")} for i, (v, t) in enumerate(jobs)]
    (work_dir / "jobs.json").write_text(json.dumps(spec), encoding="utf-8")
    (work_dir / "tts.ps1").write_text(PS_SCRIPT, encoding="utf-8")
    subprocess.run(["powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", str(work_dir / "tts.ps1"),
                    "-JobsPath", str(work_dir / "jobs.json")], check=True, capture_output=True)
    out = []
    for job in spec:
        with wave.open(job["out"], "rb") as wf:
            assert wf.getframerate() == 16000 and wf.getnchannels() == 1 and wf.getsampwidth() == 2
            pcm = np.frombuffer(wf.readframes(wf.getnframes()), dtype=np.int16)
        out.append(pcm.astype(np.float32) / 32768.0)
    return out
