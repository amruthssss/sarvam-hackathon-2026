#!/usr/bin/env python3
"""Speak a test phrase into the running emulator's microphone.

Developer tool for testing NativeGuide's voice flow without talking into a real
microphone. It turns a phrase into a 16 kHz mono WAV with 1.5 s of leading
silence, using the operating system's own offline voice (System.Speech on
Windows, `say` on macOS, espeak-ng on Linux), then streams that WAV into the
Android emulator's virtual microphone through the emulator's local gRPC
`injectAudio` endpoint, so the app hears it as live mic input.

Usage:
    python scripts/speak_to_emulator.py "Make the text bigger"
    python scripts/speak_to_emulator.py --check            # detect, grant mic, no audio
    python scripts/speak_to_emulator.py --list-voices
    python scripts/speak_to_emulator.py --wav phrase.wav   # inject an existing WAV

Flow: run the script, then tap the NativeGuide bubble to start listening (the
script waits up to --wait seconds for the app to open the mic). When the
phrase has played, tap the bubble again to stop and send.

Dependencies (grpcio, grpcio-tools, protobuf) live in scripts/.venv; the script
re-runs itself with that interpreter when they are missing from the current one.
The emulator's access token is read from its local discovery file and is never
printed.
"""

from __future__ import annotations

import argparse
import array
import dataclasses
import hashlib
import importlib.metadata
import os
import platform
import re
import shutil
import subprocess
import sys
import tempfile
import time
import wave
from collections.abc import Callable, Mapping
from pathlib import Path
from types import ModuleType

APP_PACKAGE = "in.nativeguide.app"
RATE = 16000
CHUNK_MS = 20
LEAD_MS = 100  # how far ahead of real time to send; the emulator buffers about 300 ms
SCRIPT_DIR = Path(__file__).resolve().parent
VENV_DIR = SCRIPT_DIR / ".venv"
DEFAULT_WAV = Path(tempfile.gettempdir()) / "nativeguide-voice" / "last-phrase.wav"


class SpeakError(Exception):
    """A problem the user can act on; printed without a traceback."""


# --- audio ---------------------------------------------------------------------


def to_pcm16_mono(raw: bytes, rate: int, channels: int, sample_width: int, target_rate: int = RATE) -> bytes:
    """Convert PCM audio to signed 16-bit little-endian mono at `target_rate`."""
    if sample_width == 1:
        samples = array.array("h", ((b - 128) << 8 for b in raw))
    elif sample_width == 2:
        samples = array.array("h")
        samples.frombytes(raw[: len(raw) - len(raw) % 2])
        if sys.byteorder == "big":
            samples.byteswap()
    else:
        raise SpeakError(f"{sample_width * 8}-bit WAV audio is not supported; use 8- or 16-bit PCM.")

    if channels > 1:
        frames = len(samples) // channels
        samples = array.array(
            "h",
            (int(sum(samples[i * channels : (i + 1) * channels]) / channels) for i in range(frames)),
        )

    if rate != target_rate and samples:
        count = round(len(samples) * target_rate / rate)
        step = rate / target_rate
        last = len(samples) - 1
        resampled = array.array("h")
        for i in range(count):
            pos = i * step
            j = int(pos)
            a = samples[min(j, last)]
            b = samples[min(j + 1, last)]
            resampled.append(round(a + (b - a) * (pos - j)))
        samples = resampled

    if sys.byteorder == "big":
        samples.byteswap()
    return samples.tobytes()


def with_leading_silence(pcm: bytes, rate: int, seconds: float) -> bytes:
    """Prefix 16-bit mono PCM with `seconds` of digital silence."""
    return bytes(2 * round(rate * seconds)) + pcm


def write_wav(path: Path, pcm: bytes, rate: int = RATE) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with wave.open(str(path), "wb") as out:
        out.setnchannels(1)
        out.setsampwidth(2)
        out.setframerate(rate)
        out.writeframes(pcm)


def read_wav_as_pcm16_mono(path: Path) -> bytes:
    try:
        with wave.open(str(path), "rb") as src:
            raw = src.readframes(src.getnframes())
            return to_pcm16_mono(raw, src.getframerate(), src.getnchannels(), src.getsampwidth())
    except (wave.Error, EOFError) as exc:
        raise SpeakError(f"{path} is not a PCM WAV file ({exc}).") from exc


def chunk_pcm(pcm: bytes, rate: int, chunk_ms: int) -> list[bytes]:
    size = rate * chunk_ms // 1000 * 2
    return [pcm[i : i + size] for i in range(0, len(pcm), size)]


# --- emulator and simulator discovery -----------------------------------------


@dataclasses.dataclass(frozen=True)
class GrpcEndpoint:
    port: int
    avd: str
    token: str = dataclasses.field(repr=False)


def parse_discovery(text: str) -> dict[str, str]:
    info: dict[str, str] = {}
    for line in text.splitlines():
        if "=" in line:
            key, value = line.split("=", 1)
            info[key.strip()] = value.strip()
    return info


def discovery_dir(system: str, env: Mapping[str, str], home: Path) -> Path:
    """Where a running emulator writes its pid_*.ini discovery file."""
    if system == "Windows":
        base = Path(env["LOCALAPPDATA"]) if "LOCALAPPDATA" in env else home / "AppData" / "Local"
        return base / "Temp" / "avd" / "running"
    if system == "Darwin":
        return home / "Library" / "Caches" / "TemporaryItems" / "avd" / "running"
    if env.get("XDG_RUNTIME_DIR"):
        return Path(env["XDG_RUNTIME_DIR"]) / "avd" / "running"
    user = env.get("USER") or env.get("USERNAME") or "user"
    return Path("/tmp") / f"android-{user}" / "avd" / "running"


def find_grpc_endpoint(running_dir: Path, serial: str) -> GrpcEndpoint:
    console_port = serial.rsplit("-", 1)[-1]
    # Newest first: a killed emulator leaves its old discovery file behind.
    for ini in sorted(running_dir.glob("pid_*.ini"), key=lambda f: f.stat().st_mtime, reverse=True):
        info = parse_discovery(ini.read_text(encoding="utf-8", errors="replace"))
        if info.get("port.serial") != console_port:
            continue
        if "grpc.port" not in info:
            raise SpeakError(
                f"{serial} has no gRPC port in its discovery file. Restart it with "
                "the SDK emulator (gRPC is on by default since emulator 30)."
            )
        return GrpcEndpoint(
            port=int(info["grpc.port"]),
            avd=info.get("avd.name", "?"),
            token=info.get("grpc.token", ""),
        )
    raise SpeakError(f"No discovery file for {serial} in {running_dir}.")


def parse_adb_emulators(adb_devices_output: str) -> list[str]:
    serials = []
    for line in adb_devices_output.splitlines():
        parts = line.split()
        if len(parts) >= 2 and parts[0].startswith("emulator-") and parts[1] == "device":
            serials.append(parts[0])
    return serials


_BOOTED = re.compile(r"\s*(.+\([0-9A-Fa-f-]{36}\))\s*\(Booted\)")


def parse_booted_simulators(simctl_output: str) -> list[str]:
    return [m.group(1) for line in simctl_output.splitlines() if (m := _BOOTED.match(line))]


def sdk_candidates(system: str, env: Mapping[str, str], home: Path) -> list[Path]:
    found = [Path(env[k]) for k in ("ANDROID_HOME", "ANDROID_SDK_ROOT") if env.get(k)]
    if system == "Windows" and env.get("LOCALAPPDATA"):
        found.append(Path(env["LOCALAPPDATA"]) / "Android" / "Sdk")
    elif system == "Darwin":
        found.append(home / "Library" / "Android" / "sdk")
    else:
        found.append(home / "Android" / "Sdk")
    return found


def find_adb(system: str) -> Path | None:
    on_path = shutil.which("adb")
    if on_path:
        return Path(on_path)
    exe = "adb.exe" if system == "Windows" else "adb"
    for sdk in sdk_candidates(system, os.environ, Path.home()):
        if (sdk / "platform-tools" / exe).exists():
            return sdk / "platform-tools" / exe
    return None


def find_proto(system: str, adb: Path) -> Path:
    sdks = [adb.resolve().parent.parent, *sdk_candidates(system, os.environ, Path.home())]
    for sdk in sdks:
        proto = sdk / "emulator" / "lib" / "emulator_controller.proto"
        if proto.exists():
            return proto
    raise SpeakError("emulator_controller.proto not found: is the Android Emulator package installed?")


# --- text to speech --------------------------------------------------------------

_PS_TTS = r"""
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Speech
$s = New-Object System.Speech.Synthesis.SpeechSynthesizer
try {
  if ($env:NG_TTS_VOICE) { $s.SelectVoice($env:NG_TTS_VOICE) }
  else {
    $v = $s.GetInstalledVoices() |
      Where-Object { $_.Enabled -and $_.VoiceInfo.Culture.Name -eq 'en-IN' } |
      Select-Object -First 1
    if ($v) { $s.SelectVoice($v.VoiceInfo.Name) }
  }
  $fmt = New-Object System.Speech.AudioFormat.SpeechAudioFormatInfo(16000,
    [System.Speech.AudioFormat.AudioBitsPerSample]::Sixteen,
    [System.Speech.AudioFormat.AudioChannel]::Mono)
  $s.SetOutputToWaveFile($env:NG_TTS_OUT, $fmt)
  $s.Speak($env:NG_TTS_TEXT)
  $s.SetOutputToNull()
  [Console]::Out.WriteLine($s.Voice.Name)
} finally { $s.Dispose() }
"""

_PS_VOICES = r"""
Add-Type -AssemblyName System.Speech
$s = New-Object System.Speech.Synthesis.SpeechSynthesizer
$s.GetInstalledVoices() | Where-Object Enabled |
  ForEach-Object { '{0}  ({1})' -f $_.VoiceInfo.Name, $_.VoiceInfo.Culture }
$s.Dispose()
"""


@dataclasses.dataclass(frozen=True)
class TtsCommand:
    argv: list[str]
    env: dict[str, str]
    stdin_text: bool  # True: phrase goes on stdin; False: caller sets NG_TTS_TEXT


def _powershell(which: Callable[[str], str | None]) -> str:
    shell = which("pwsh") or which("powershell")  # pwsh also sees the OneCore voices (e.g. en-IN)
    if not shell:
        raise SpeakError("PowerShell not found; it is needed for Windows text-to-speech.")
    return shell


def tts_command(
    system: str, out_path: Path, voice: str | None, which: Callable[[str], str | None] = shutil.which
) -> TtsCommand:
    """Build the offline TTS command. The phrase is never put on the command line."""
    if system == "Windows":
        env = {"NG_TTS_OUT": str(out_path)}
        if voice:
            env["NG_TTS_VOICE"] = voice
        argv = [_powershell(which), "-NoProfile", "-NonInteractive", "-Command", _PS_TTS]
        return TtsCommand(argv, env, stdin_text=False)
    if system == "Darwin":
        say = which("say")
        if not say:
            raise SpeakError("`say` not found.")
        argv = [say, "-o", str(out_path), "--file-format=WAVE", "--data-format=LEI16@16000"]
        if voice:
            argv += ["-v", voice]
        return TtsCommand([*argv, "-f", "-"], {}, stdin_text=True)
    if system == "Linux":
        exe = which("espeak-ng") or which("espeak")
        if not exe:
            raise SpeakError("Install espeak-ng for text-to-speech: sudo apt install espeak-ng")
        argv = [exe, "--stdin", "-w", str(out_path)]
        if voice:
            argv += ["-v", voice]
        return TtsCommand(argv, {}, stdin_text=True)
    raise SpeakError(f"Text-to-speech is not set up for {system}; pass --wav instead.")


def synthesize(system: str, text: str, voice: str | None) -> tuple[bytes, str]:
    """Speak `text` with the OS voice; return 16 kHz mono PCM and the voice used."""
    with tempfile.TemporaryDirectory(prefix="ng-tts-") as tmp:
        raw = Path(tmp) / "tts.wav"
        cmd = tts_command(system, raw, voice)
        env = {**os.environ, **cmd.env}
        if not cmd.stdin_text:
            env["NG_TTS_TEXT"] = text
        try:
            done = subprocess.run(
                cmd.argv,
                input=text if cmd.stdin_text else None,
                env=env,
                capture_output=True,
                text=True,
                encoding="utf-8",
                errors="replace",
                timeout=120,
                check=False,
            )
        except subprocess.TimeoutExpired as exc:
            raise SpeakError("Text-to-speech timed out.") from exc
        if done.returncode != 0 or not raw.exists():
            detail = (done.stderr or done.stdout).strip().splitlines()[-3:]
            raise SpeakError("Text-to-speech failed: " + " ".join(detail))
        used = done.stdout.strip().splitlines()[-1] if done.stdout.strip() else (voice or "default")
        return read_wav_as_pcm16_mono(raw), used


def list_voices(system: str) -> str:
    if system == "Windows":
        argv = [_powershell(shutil.which), "-NoProfile", "-NonInteractive", "-Command", _PS_VOICES]
    elif system == "Darwin":
        argv = ["say", "-v", "?"]
    else:
        argv = [shutil.which("espeak-ng") or "espeak", "--voices"]
    done = subprocess.run(argv, capture_output=True, text=True, errors="replace", check=False)
    return done.stdout


# --- virtual audio routing (fallback when gRPC injection is unavailable) ---------


def routing_guidance(system: str) -> str:
    if system == "Windows":
        steps = """\
  1. Install VB-CABLE (free): https://vb-audio.com/Cable/ and reboot if asked.
  2. Sound settings > Input: make "CABLE Output (VB-Audio Virtual Cable)" the default.
  3. Sound settings > Output: make "CABLE Input (VB-Audio Virtual Cable)" the default
     while testing (switch back to your speakers afterwards).
  4. Start the emulator with -allow-host-audio, or turn on Extended controls >
     Microphone > "Virtual microphone uses host audio input".
  5. Re-run with --play-host: the phrase plays into the cable and the emulator hears it."""
    elif system == "Darwin":
        steps = """\
  1. Install BlackHole: brew install blackhole-2ch
  2. System Settings > Sound: set Input to "BlackHole 2ch", and Output to
     "BlackHole 2ch" while testing.
  3. Android emulator: start it with -allow-host-audio.
     iOS Simulator: I/O > Audio Input > BlackHole 2ch.
  4. Re-run with --play-host."""
    else:
        steps = """\
  1. Create a PulseAudio null-sink and use its monitor as the default input:
       pactl load-module module-null-sink sink_name=ng_mic
       pactl load-module module-remap-source master=ng_mic.monitor source_name=ng_mic_in
       pactl set-default-source ng_mic_in
  2. Start the emulator with -allow-host-audio.
  3. Re-run as: PULSE_SINK=ng_mic python scripts/speak_to_emulator.py "phrase" --play-host"""
    return "Virtual audio routing (only needed when gRPC injection is unavailable):\n" + steps


def play_on_host(system: str, wav: Path) -> None:
    """Play the WAV on the host's default output (routed to a virtual cable)."""
    if system == "Windows":
        argv = [
            _powershell(shutil.which),
            "-NoProfile",
            "-NonInteractive",
            "-Command",
            "(New-Object System.Media.SoundPlayer $env:NG_WAV).PlaySync()",
        ]
    elif system == "Darwin":
        argv = ["afplay", str(wav)]
    else:
        argv = [shutil.which("paplay") or "aplay", str(wav)]
    subprocess.run(argv, env={**os.environ, "NG_WAV": str(wav)}, check=True)


# --- adb ------------------------------------------------------------------------------


def adb(adb_path: Path, *args: str, serial: str | None = None, timeout: int = 20) -> str:
    argv = [str(adb_path), *(["-s", serial] if serial else []), *args]
    done = subprocess.run(
        argv, capture_output=True, text=True, errors="replace", timeout=timeout, check=False
    )
    return done.stdout


def grant_microphone(adb_path: Path, serial: str, package: str) -> str:
    if "package:" not in adb(adb_path, "shell", "pm", "path", package, serial=serial):
        return f"{package} is not installed on {serial}; skipped the microphone grant."
    adb(adb_path, "shell", "pm", "grant", package, "android.permission.RECORD_AUDIO", serial=serial)
    dump = adb(adb_path, "shell", "dumpsys", "package", package, serial=serial)
    granted = "android.permission.RECORD_AUDIO: granted=true" in dump
    return f"Microphone permission for {package}: {'granted' if granted else 'NOT granted'}."


_REC_EVENT = re.compile(r"\brec (start|update|stop|release)\b.*?\briid:(\d+)")
_PACK = re.compile(r"pack:(\S*)")
_UID = re.compile(r"uid:(\d+)")


def is_app_recording(dumpsys_audio: str, package: str, uid: int | None) -> bool:
    """True when the recording events in `dumpsys audio` show `package` (or its uid) still recording.

    Android logs lines such as `rec start riid:311 uid:10141 ... pack:in.nativeguide.app`
    and later `rec stop riid:311 ...`; a recording whose last event is start or update is live.
    """
    last_event: dict[str, str] = {}
    for line in dumpsys_audio.splitlines():
        event = _REC_EVENT.search(line)
        if not event:
            continue
        pack = _PACK.search(line)
        rec_uid = _UID.search(line)
        by_package = pack is not None and pack.group(1) == package
        by_uid = uid is not None and rec_uid is not None and int(rec_uid.group(1)) == uid
        if by_package or by_uid:
            last_event[event.group(2)] = event.group(1)
    return any(kind in ("start", "update") for kind in last_event.values())


def parse_app_uid(dumpsys_package: str) -> int | None:
    found = re.search(r"userId=(\d+)", dumpsys_package)
    return int(found.group(1)) if found else None


def wait_until_recording(adb_path: Path, serial: str, package: str, wait_s: float) -> bool:
    uid = parse_app_uid(adb(adb_path, "shell", "dumpsys", "package", package, serial=serial))
    deadline = time.monotonic() + wait_s
    while time.monotonic() < deadline:
        if is_app_recording(adb(adb_path, "shell", "dumpsys", "audio", serial=serial), package, uid):
            return True
        time.sleep(0.2)
    return False


def send_offset(index: int, chunk_ms: int, lead_ms: int) -> float:
    """Seconds after the start at which packet `index` may be sent."""
    return max(0.0, (index * chunk_ms - lead_ms) / 1000)


# --- gRPC injection -----------------------------------------------------------------------


def _grpc_available() -> bool:
    try:
        import grpc  # noqa: F401
        import grpc_tools  # noqa: F401
    except ImportError:
        return False
    return True


def _rerun_in_venv() -> int | None:
    """Re-run under scripts/.venv when grpc is missing here; None if not possible."""
    venv_py = VENV_DIR / ("Scripts/python.exe" if os.name == "nt" else "bin/python")
    if _grpc_available() or not venv_py.exists() or Path(sys.executable).resolve() == venv_py.resolve():
        return None
    return subprocess.run(
        [str(venv_py), str(Path(__file__).resolve()), *sys.argv[1:]], check=False
    ).returncode


def _require_grpc() -> None:
    if not _grpc_available():
        raise SpeakError(
            "grpcio is not installed. Set up the local venv once:\n"
            "  uv venv scripts/.venv && uv pip install --python scripts/.venv -r scripts/requirements-voice.txt"
        )


def load_stubs(proto: Path) -> tuple[ModuleType, ModuleType]:
    """Compile the SDK's emulator_controller.proto once and import the stubs."""
    import grpc_tools
    from grpc_tools import protoc

    stamp = proto.read_bytes() + importlib.metadata.version("grpcio-tools").encode()
    out = Path(tempfile.gettempdir()) / "nativeguide-emulator-stubs" / hashlib.sha256(stamp).hexdigest()[:16]
    if not (out / "emulator_controller_pb2_grpc.py").exists():
        out.mkdir(parents=True, exist_ok=True)
        well_known = Path(grpc_tools.__file__).parent / "_proto"
        code = protoc.main(
            [
                "protoc",
                f"-I{proto.parent}",
                f"-I{well_known}",
                f"--python_out={out}",
                f"--grpc_python_out={out}",
                str(proto),
            ]
        )
        if code != 0:
            raise SpeakError("Could not compile the emulator's gRPC definitions.")
    sys.path.insert(0, str(out))
    import emulator_controller_pb2 as pb
    import emulator_controller_pb2_grpc as rpc

    return pb, rpc


class Injector:
    def __init__(self, endpoint: GrpcEndpoint, proto: Path) -> None:
        import grpc

        self._grpc = grpc
        self._pb, rpc = load_stubs(proto)
        self._channel = grpc.insecure_channel(f"localhost:{endpoint.port}")
        self._stub = rpc.EmulatorControllerStub(self._channel)
        self._md = [("authorization", f"Bearer {endpoint.token}")]

    def close(self) -> None:
        self._channel.close()

    def host_mic_enabled(self) -> bool:
        from google.protobuf import empty_pb2

        try:
            state = self._stub.getMicrophoneState(empty_pb2.Empty(), metadata=self._md, timeout=5)
        except self._grpc.RpcError as exc:
            raise SpeakError(f"Emulator gRPC endpoint refused the call: {exc.code().name}.") from exc
        return bool(state.realAudioEnabled)

    def inject(self, pcm: bytes) -> float:
        """Stream `pcm` into the emulator mic at real-time pace; return seconds taken.

        MODE_REAL_TIME never makes the emulator wait for a reader: in the default
        blocking mode an unread stream can stall the whole emulator.
        """
        pb = self._pb
        fmt = pb.AudioFormat(
            samplingRate=RATE,
            channels=pb.AudioFormat.Mono,
            format=pb.AudioFormat.AUD_FMT_S16,
            mode=pb.AudioFormat.MODE_REAL_TIME,
        )
        chunks = chunk_pcm(pcm, RATE, CHUNK_MS)
        started = time.monotonic()

        def packets():  # type: ignore[no-untyped-def]
            for i, chunk in enumerate(chunks):
                delay = started + send_offset(i, CHUNK_MS, LEAD_MS) - time.monotonic()
                if delay > 0:
                    time.sleep(delay)
                packet = pb.AudioPacket(timestamp=time.time_ns() // 1000, audio=chunk)
                if i == 0:
                    packet.format.CopyFrom(fmt)
                yield packet

        try:
            self._stub.injectAudio(packets(), metadata=self._md, timeout=len(pcm) / (2 * RATE) + 10)
        except self._grpc.RpcError as exc:
            raise SpeakError(f"Audio injection failed: {exc.code().name} ({exc.details()}).") from exc
        return time.monotonic() - started


# --- main ---------------------------------------------------------------------------------


def _parse_args(argv: list[str]) -> argparse.Namespace:
    p = argparse.ArgumentParser(
        description="Speak a phrase into the running emulator's microphone (dev tool).",
    )
    p.add_argument("text", nargs="?", help="phrase to speak")
    p.add_argument("--wav", type=Path, help="inject this WAV instead of synthesizing text")
    p.add_argument("--voice", help="TTS voice name (default: an en-IN voice if installed)")
    p.add_argument("--silence", type=float, default=1.5, help="leading silence in seconds (default 1.5)")
    p.add_argument(
        "--save", type=Path, default=DEFAULT_WAV, help=f"where to write the WAV (default {DEFAULT_WAV})"
    )
    p.add_argument("--serial", help="emulator serial when several are running, e.g. emulator-5554")
    p.add_argument(
        "--package", default=APP_PACKAGE, help=f"Android app to grant the mic to (default {APP_PACKAGE})"
    )
    p.add_argument("--bundle-id", help="iOS Simulator app bundle id to grant the mic to")
    p.add_argument("--no-grant", action="store_true", help="skip the microphone permission grant")
    p.add_argument(
        "--wait", type=float, default=60, help="seconds to wait for the app to start listening (default 60)"
    )
    p.add_argument(
        "--no-wait",
        action="store_true",
        help="send at once instead of waiting until the app is recording (audio is lost if it is not)",
    )
    p.add_argument(
        "--play-host",
        action="store_true",
        help="play on the host output (virtual-cable routing) instead of gRPC",
    )
    p.add_argument("--check", action="store_true", help="detect and prepare only; no audio")
    p.add_argument("--list-voices", action="store_true", help="list the installed TTS voices and exit")
    args = p.parse_args(argv)
    if not (args.check or args.list_voices) and not args.text and not args.wav:
        p.error("give a phrase to speak, or --wav, --check or --list-voices")
    return args


def _build_audio(system: str, args: argparse.Namespace) -> bytes:
    if args.wav:
        pcm, source = read_wav_as_pcm16_mono(args.wav), str(args.wav)
    else:
        pcm, used = synthesize(system, args.text, args.voice)
        source = f'voice "{used}"'
    if not pcm:
        raise SpeakError("The audio is empty.")
    pcm = with_leading_silence(pcm, RATE, args.silence)
    write_wav(args.save, pcm)
    print(
        f"Audio: {len(pcm) / (2 * RATE):.1f} s at 16 kHz mono ({source}, {args.silence:g} s lead-in) -> {args.save}"
    )
    return pcm


def _android(system: str, adb_path: Path, serials: list[str], args: argparse.Namespace) -> int:
    if args.serial:
        if args.serial not in serials:
            raise SpeakError(f"{args.serial} is not a running emulator (found: {', '.join(serials)}).")
        serial = args.serial
    elif len(serials) > 1:
        raise SpeakError(f"Several emulators are running ({', '.join(serials)}); pick one with --serial.")
    else:
        serial = serials[0]
    if adb(adb_path, "shell", "getprop", "sys.boot_completed", serial=serial).strip() != "1":
        raise SpeakError(f"{serial} has not finished booting.")
    print(f"Android emulator: {serial}")
    if not args.no_grant:
        print(grant_microphone(adb_path, serial, args.package))

    try:
        endpoint = find_grpc_endpoint(discovery_dir(system, os.environ, Path.home()), serial)
        _require_grpc()
        injector = Injector(endpoint, find_proto(system, adb_path))
        host_mic = injector.host_mic_enabled()
    except SpeakError as exc:
        print(f"gRPC injectAudio: unavailable ({exc})")
        print(routing_guidance(system))
        if args.play_host and not args.check:
            _build_audio(system, args)
            play_on_host(system, args.save)
            print("Played on the host output.")
            return 0
        return 0 if args.check else 1

    try:
        mic = "on" if host_mic else "off"
        print(f"gRPC injectAudio: available on port {endpoint.port} (AVD {endpoint.avd}; host mic {mic})")
        if args.check:
            return 0
        pcm = _build_audio(system, args)
        if args.play_host:
            play_on_host(system, args.save)
            print("Played on the host output.")
            return 0
        if not args.no_wait:
            print(f"Tap the NativeGuide bubble to start listening (waiting up to {args.wait:g} s)...")
            if not wait_until_recording(adb_path, serial, args.package, args.wait):
                raise SpeakError(
                    f"{args.package} did not start recording within {args.wait:g} s; nothing was sent."
                )
            print("The app is recording. Speaking now.")
        took = injector.inject(pcm)
        print(f"Done: sent {took:.1f} s of audio. Tap the bubble again to stop and send.")
        return 0
    finally:
        injector.close()


def _ios(system: str, sims: list[str], args: argparse.Namespace) -> int:
    print(f"iOS Simulator: {sims[0]}")
    if args.bundle_id and not args.no_grant:
        subprocess.run(
            ["xcrun", "simctl", "privacy", "booted", "grant", "microphone", args.bundle_id], check=False
        )
        print(f"Microphone permission granted to {args.bundle_id}.")
    print("The iOS Simulator has no audio-injection API; it hears the Mac's input device.")
    print(routing_guidance(system))
    if args.check:
        return 0
    _build_audio(system, args)
    if args.play_host:
        play_on_host(system, args.save)
        print("Played on the host output.")
        return 0
    return 1


def main(argv: list[str] | None = None) -> int:
    for stream in (sys.stdout, sys.stderr):
        if hasattr(stream, "reconfigure"):
            stream.reconfigure(errors="replace", line_buffering=True)  # progress shows up live in logs
    args = _parse_args(sys.argv[1:] if argv is None else argv)
    system = platform.system()
    if argv is None and not args.list_voices and (code := _rerun_in_venv()) is not None:
        return code
    try:
        if args.list_voices:
            print(list_voices(system), end="")
            return 0
        print(f"OS: {system} {platform.release()}")
        adb_path = find_adb(system)
        serials = parse_adb_emulators(adb(adb_path, "devices")) if adb_path else []
        if serials and adb_path:
            return _android(system, adb_path, serials, args)
        sims: list[str] = []
        if system == "Darwin" and shutil.which("xcrun"):
            out = subprocess.run(
                ["xcrun", "simctl", "list", "devices", "booted"], capture_output=True, text=True, check=False
            ).stdout
            sims = parse_booted_simulators(out)
        if sims:
            return _ios(system, sims, args)
        raise SpeakError(
            "No running Android emulator or iOS Simulator found"
            + ("" if adb_path else " (adb is not on PATH or in the Android SDK)")
            + "."
        )
    except SpeakError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
