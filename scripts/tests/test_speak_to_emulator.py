"""Tests for the offline parts of scripts/speak_to_emulator.py (no emulator needed).

Run: scripts/.venv/Scripts/python -m pytest scripts/tests/test_speak_to_emulator.py
"""

from __future__ import annotations

import array
import importlib.util
import sys
import wave
from pathlib import Path

import pytest

_SCRIPT = Path(__file__).resolve().parents[1] / "speak_to_emulator.py"
_spec = importlib.util.spec_from_file_location("speak_to_emulator", _SCRIPT)
assert _spec is not None and _spec.loader is not None
ste = importlib.util.module_from_spec(_spec)
sys.modules["speak_to_emulator"] = ste
_spec.loader.exec_module(ste)


def _pcm16(*samples: int) -> bytes:
    return array.array("h", samples).tobytes()


def _samples(pcm: bytes) -> list[int]:
    return list(array.array("h", pcm))


# --- audio -------------------------------------------------------------------


def test_leading_silence_is_one_and_a_half_seconds_of_zero_samples_at_16k() -> None:
    out = ste.with_leading_silence(_pcm16(100, -100), rate=16000, seconds=1.5)
    samples = _samples(out)
    assert len(samples) == 24000 + 2
    assert set(samples[:24000]) == {0}
    assert samples[24000:] == [100, -100]


def test_16k_mono_16bit_audio_passes_through_unchanged() -> None:
    pcm = _pcm16(1, 2, 3, 4)
    assert ste.to_pcm16_mono(pcm, rate=16000, channels=1, sample_width=2) == pcm


def test_stereo_is_mixed_down_to_mono() -> None:
    pcm = _pcm16(100, 300, -200, 0)  # two stereo frames
    assert _samples(ste.to_pcm16_mono(pcm, rate=16000, channels=2, sample_width=2)) == [200, -100]


def test_unsigned_8bit_is_widened_to_signed_16bit() -> None:
    pcm = bytes([128, 255, 0])  # silence, near max, min
    assert _samples(ste.to_pcm16_mono(pcm, rate=16000, channels=1, sample_width=1)) == [
        0,
        127 << 8,
        -128 << 8,
    ]


def test_32k_audio_is_resampled_to_half_as_many_16k_samples() -> None:
    pcm = _pcm16(*range(0, 3200, 10))  # 320 samples = 10 ms at 32 kHz
    out = _samples(ste.to_pcm16_mono(pcm, rate=32000, channels=1, sample_width=2))
    assert len(out) == 160
    assert out[0] == 0
    assert out[1] == 20  # every other sample of a straight line


def test_22050_audio_is_resampled_to_the_16k_duration() -> None:
    pcm = _pcm16(*([500] * 22050))  # one second
    out = _samples(ste.to_pcm16_mono(pcm, rate=22050, channels=1, sample_width=2))
    assert len(out) == 16000
    assert set(out) == {500}


def test_unsupported_sample_width_is_refused() -> None:
    with pytest.raises(ste.SpeakError, match="24-bit"):
        ste.to_pcm16_mono(b"\x00" * 6, rate=16000, channels=1, sample_width=3)


def test_wav_round_trip_writes_16k_mono_16bit(tmp_path: Path) -> None:
    path = tmp_path / "phrase.wav"
    ste.write_wav(path, _pcm16(1, -1, 2))
    with wave.open(str(path), "rb") as w:
        assert (w.getframerate(), w.getnchannels(), w.getsampwidth()) == (16000, 1, 2)
    assert _samples(ste.read_wav_as_pcm16_mono(path)) == [1, -1, 2]


def test_any_wav_is_read_back_as_16k_mono(tmp_path: Path) -> None:
    path = tmp_path / "stereo44.wav"
    with wave.open(str(path), "wb") as w:
        w.setnchannels(2)
        w.setsampwidth(2)
        w.setframerate(44100)
        w.writeframes(_pcm16(*([1000, 1000] * 44100)))  # one second of stereo
    out = _samples(ste.read_wav_as_pcm16_mono(path))
    assert len(out) == 16000
    assert set(out) == {1000}


def test_audio_is_sent_in_20ms_chunks() -> None:
    pcm = _pcm16(*([7] * 700))  # 700 samples: two full 320-sample chunks and a tail
    chunks = ste.chunk_pcm(pcm, rate=16000, chunk_ms=20)
    assert [len(c) for c in chunks] == [640, 640, 120]
    assert b"".join(chunks) == pcm


# --- emulator discovery --------------------------------------------------------


_INI = """\
port.serial=5554
avd.name=ng_api34
grpc.token=not-a-real-token
grpc.port=8554
cmdline="emulator" "-avd" "ng_api34"
"""


def test_discovery_file_is_parsed_into_keys() -> None:
    info = ste.parse_discovery(_INI)
    assert info["port.serial"] == "5554"
    assert info["grpc.port"] == "8554"
    assert info["cmdline"] == '"emulator" "-avd" "ng_api34"'


def test_grpc_endpoint_is_found_for_the_emulator_serial(tmp_path: Path) -> None:
    (tmp_path / "pid_1.ini").write_text(_INI.replace("5554", "5556").replace("8554", "8556"))
    (tmp_path / "pid_2.ini").write_text(_INI)
    endpoint = ste.find_grpc_endpoint(tmp_path, "emulator-5554")
    assert endpoint.port == 8554
    assert endpoint.token == "not-a-real-token"
    assert endpoint.avd == "ng_api34"


def test_a_stale_discovery_file_from_a_killed_emulator_loses_to_the_newest(tmp_path: Path) -> None:
    import os

    stale = tmp_path / "pid_1.ini"
    stale.write_text(_INI.replace("8554", "8999"))
    os.utime(stale, (1_000_000, 1_000_000))
    (tmp_path / "pid_9.ini").write_text(_INI)
    assert ste.find_grpc_endpoint(tmp_path, "emulator-5554").port == 8554


def test_endpoint_repr_never_shows_the_token(tmp_path: Path) -> None:
    (tmp_path / "pid_2.ini").write_text(_INI)
    endpoint = ste.find_grpc_endpoint(tmp_path, "emulator-5554")
    assert "not-a-real-token" not in repr(endpoint)
    assert "not-a-real-token" not in str(endpoint)


def test_missing_discovery_file_is_reported(tmp_path: Path) -> None:
    with pytest.raises(ste.SpeakError, match="emulator-5554"):
        ste.find_grpc_endpoint(tmp_path, "emulator-5554")


def test_discovery_file_without_grpc_port_is_reported(tmp_path: Path) -> None:
    (tmp_path / "pid_2.ini").write_text("port.serial=5554\n")
    with pytest.raises(ste.SpeakError, match="gRPC"):
        ste.find_grpc_endpoint(tmp_path, "emulator-5554")


@pytest.mark.parametrize(
    ("system", "env", "expected"),
    [
        (
            "Windows",
            {"LOCALAPPDATA": "C:/Users/u/AppData/Local"},
            "C:/Users/u/AppData/Local/Temp/avd/running",
        ),
        ("Darwin", {}, "/home/u/Library/Caches/TemporaryItems/avd/running"),
        ("Linux", {"XDG_RUNTIME_DIR": "/run/user/1000"}, "/run/user/1000/avd/running"),
    ],
)
def test_discovery_directory_per_os(system: str, env: dict[str, str], expected: str) -> None:
    assert ste.discovery_dir(system, env, Path("/home/u")) == Path(expected)


def test_linux_discovery_directory_without_runtime_dir_uses_tmp() -> None:
    got = ste.discovery_dir("Linux", {"USER": "u"}, Path("/home/u"))
    assert got == Path("/tmp/android-u/avd/running")


def test_only_booted_emulators_are_listed_from_adb_devices() -> None:
    out = "List of devices attached\nemulator-5554\tdevice\nemulator-5556\toffline\nR58M12345\tdevice\n\n"
    assert ste.parse_adb_emulators(out) == ["emulator-5554"]


def test_booted_ios_simulators_are_listed() -> None:
    out = (
        "== Devices ==\n"
        "-- iOS 18.2 --\n"
        "    iPhone 16 (1A2B3C4D-0000-0000-0000-000000000000) (Booted) \n"
        "    iPhone 15 (5E6F7A8B-0000-0000-0000-000000000000) (Shutdown) \n"
    )
    assert ste.parse_booted_simulators(out) == ["iPhone 16 (1A2B3C4D-0000-0000-0000-000000000000)"]


# --- only inject while the app is recording -------------------------------------------

# The recording events log from `dumpsys audio`, as the Android 14 emulator prints it.
_EVENTS = (
    "RecordActivityMonitor dump time: 11:37:21 PM\n"
    "\n"
    "\n"
    "Events log: recording activity received by AudioService\n"
    "12-28 23:31:27:411 rec update riid:279 uid:10141 session:273 src:MIC not silenced"
    " pack:in.nativeguide.app\n"
    "12-28 23:31:37:234 rec stop riid:279 uid:10141 session:273 src:MIC not silenced"
    " pack:in.nativeguide.app\n"
    "12-28 23:35:49:776 rec start riid:311 uid:10141 session:337 src:MIC not silenced"
    " pack:in.nativeguide.app\n"
)
_STOP_311 = (
    "12-28 23:36:19:892 rec stop riid:311 uid:10141 session:337 src:MIC not silenced"
    " pack:in.nativeguide.app\n"
)


def test_a_started_recording_by_the_app_is_seen() -> None:
    assert ste.is_app_recording(_EVENTS, "in.nativeguide.app", uid=None)


def test_a_recording_that_has_stopped_is_not_counted() -> None:
    assert not ste.is_app_recording(_EVENTS + _STOP_311, "in.nativeguide.app", uid=None)


def test_an_updated_recording_still_counts_as_recording() -> None:
    text = (
        _EVENTS
        + _STOP_311
        + (
            "12-28 23:40:01:000 rec update riid:319 uid:10141 session:345 src:MIC not silenced"
            " pack:in.nativeguide.app\n"
        )
    )
    assert ste.is_app_recording(text, "in.nativeguide.app", uid=None)


def test_another_app_recording_is_not_counted() -> None:
    text = (
        _EVENTS
        + _STOP_311
        + (
            "12-28 23:40:01:000 rec start riid:400 uid:10150 session:350 src:MIC not silenced"
            " pack:com.other.app\n"
        )
    )
    assert not ste.is_app_recording(text, "in.nativeguide.app", uid=10141)


def test_a_recording_without_a_package_name_is_matched_by_uid() -> None:
    text = _EVENTS.replace("pack:in.nativeguide.app", "pack:")
    assert ste.is_app_recording(text, "in.nativeguide.app", uid=10141)
    assert not ste.is_app_recording(text, "in.nativeguide.app", uid=10999)


def test_no_recording_events_means_not_recording() -> None:
    assert not ste.is_app_recording("AudioService dump\n", "in.nativeguide.app", uid=10141)


def test_the_app_uid_is_read_from_dumpsys_package() -> None:
    text = "Packages:\n  Package [in.nativeguide.app] (1a2b):\n    userId=10190\n    pkg=Package{...}\n"
    assert ste.parse_app_uid(text) == 10190
    assert ste.parse_app_uid("nothing here") is None


def test_packets_are_paced_a_little_ahead_of_real_time() -> None:
    # 20 ms packets, 100 ms ahead: the first five go at once, then one every 20 ms.
    offsets = [ste.send_offset(i, chunk_ms=20, lead_ms=100) for i in range(8)]
    assert offsets == pytest.approx([0, 0, 0, 0, 0, 0, 0.02, 0.04])


def test_the_lead_stays_inside_the_emulator_buffer() -> None:
    assert ste.LEAD_MS + ste.CHUNK_MS < 300


# --- text to speech -----------------------------------------------------------


@pytest.mark.parametrize("system", ["Windows", "Darwin", "Linux"])
def test_the_phrase_never_goes_on_the_tts_command_line(system: str, tmp_path: Path) -> None:
    phrase = '"; rm -rf / & echo pwned'
    cmd = ste.tts_command(system, tmp_path / "out.wav", voice=None, which=lambda name: name)
    assert all(phrase not in part for part in cmd.argv)
    assert cmd.env.get("NG_TTS_TEXT") is None  # the caller adds the text, never the builder


def test_windows_tts_uses_system_speech_at_16k_mono() -> None:
    cmd = ste.tts_command("Windows", Path("C:/t/out.wav"), voice="Microsoft Heera", which=lambda n: n)
    script = cmd.argv[-1]
    assert "System.Speech" in script
    assert "SpeechAudioFormatInfo(16000" in script
    assert cmd.env["NG_TTS_OUT"] == str(Path("C:/t/out.wav"))
    assert cmd.env["NG_TTS_VOICE"] == "Microsoft Heera"
    assert cmd.stdin_text is False


def test_macos_tts_uses_say_reading_the_phrase_from_stdin() -> None:
    cmd = ste.tts_command("Darwin", Path("/t/out.wav"), voice=None, which=lambda n: n)
    assert cmd.argv[0] == "say"
    assert "--data-format=LEI16@16000" in cmd.argv
    assert cmd.argv[-2:] == ["-f", "-"]
    assert cmd.stdin_text is True


def test_linux_tts_needs_espeak() -> None:
    with pytest.raises(ste.SpeakError, match="espeak"):
        ste.tts_command("Linux", Path("/t/out.wav"), voice=None, which=lambda n: None)


def test_linux_tts_prefers_espeak_ng() -> None:
    cmd = ste.tts_command("Linux", Path("/t/out.wav"), voice="en-us", which=lambda n: n)
    assert cmd.argv[:2] == ["espeak-ng", "--stdin"]
    assert "-v" in cmd.argv


# --- routing guidance --------------------------------------------------------


@pytest.mark.parametrize(
    ("system", "names"),
    [("Windows", "VB-CABLE"), ("Darwin", "BlackHole"), ("Linux", "module-null-sink")],
)
def test_routing_guidance_names_the_virtual_cable_for_each_os(system: str, names: str) -> None:
    text = ste.routing_guidance(system)
    assert names in text
    assert "--play-host" in text
