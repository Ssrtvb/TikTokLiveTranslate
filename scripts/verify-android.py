#!/usr/bin/env python3
"""Install the isolated debug fixture and run the general Android test suite.

Usage (build the debug and androidTest APKs separately first):
    python3 scripts/verify-android.py --serial emulator-5554 --output /tmp/tlt-android
    python3 scripts/verify-android.py --serial emulator-5554 --skip-retry --output /tmp/tlt-android
    python3 scripts/verify-android.py --serial emulator-5554 --only-scenario liveCaptionHistoryAndGestures
    python3 scripts/verify-android.py --adb /path/to/platform-tools/adb --serial DEVICE

Only the independent debug fixture and its test APK are used. HTTP requests use the
fixture's local loopback mock server and dummy credential. This script does not read old
module configuration, retrieve real API settings, change Xposed module enablement,
uninstall packages, build APKs, or start/stop an emulator. Installation uses -r -t
to preserve existing app data. The fixture restores its own public settings after
testing. TikTok is not needed. Requires Python 3.9+ and an already running device.
By default all 141 general scenarios run. --skip-retry runs 116 and verifies that 25
retry-related scenarios were explicitly skipped, including the failure-row check.
"""

import argparse
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import time


PROJECT = Path(__file__).resolve().parents[1]
BASE_APPLICATION_ID = "com.ssrtvb.tiktoklivetranslate"
APPLICATION_ID = BASE_APPLICATION_ID + ".debug"
RUNNER = BASE_APPLICATION_ID + ".LiveTranslationInstrumentation"
RUNNER_SOURCE = (PROJECT / "app/src/androidTest/java/com/ssrtvb/tiktoklivetranslate/"
                 "LiveTranslationInstrumentation.java")
EXPECTED_TESTS = 141
RETRY_TESTS = 25
EXPECTED_SCREENSHOTS = {
    "incoming-progress.png",
    "incoming-pending-compact.png",
    "incoming-stream-preview-compact.png",
    "incoming-nonstream-animation-compact.png",
    "incoming-translated.png",
    "incoming-copy-completed.png",
    "copy-light.png",
    "copy-dark.png",
    "incoming-host-intro.png",
    "incoming-pinned-expanded.png",
    "incoming-nonstream-reveal.png",
    "incoming-stream-preview.png",
    "incoming-stream-incomplete.png",
    "incoming-buffered-reveal.png",
} | {
    "live-settings-{}-{}.png".format(theme, state)
    for theme in ("light", "dark")
    for state in (
        "page", "translation-error", "skip-languages-sheet",
        "skip-languages", "skip-languages-custom", "models-error", "keyboard",
        "prompt", "timeout", "translation-color", "animation-settings", "more",
    )
}


class VerificationError(Exception):
    pass


def arguments():
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--adb", help="adb executable (default: Android SDK, then PATH)")
    parser.add_argument("--serial", default=os.environ.get("ANDROID_SERIAL"),
                        help="device serial (default: ANDROID_SERIAL or the sole online device)")
    parser.add_argument("--output", type=Path,
                        default=PROJECT / "build" / "verification" / "android" /
                        datetime.now().strftime("%Y%m%d-%H%M%S"),
                        help="directory for logs, result.json and screenshots")
    parser.add_argument("--debug-apk", type=Path,
                        default=PROJECT / "app/build/outputs/apk/debug/app-debug.apk",
                        help="existing debug APK, beside Gradle output-metadata.json")
    parser.add_argument("--test-apk", type=Path,
                        default=PROJECT / "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk",
                        help="existing androidTest APK, beside Gradle output-metadata.json")
    parser.add_argument("--application-id", default=APPLICATION_ID,
                        help="independent application ID of the debug build")
    parser.add_argument("--timeout", type=int, default=600,
                        help="instrumentation timeout in seconds (default: 600)")
    parser.add_argument("--skip-retry", action="store_true",
                        help="skip 25 retry-related scenarios; run and require the other 116")
    parser.add_argument("--only-scenario",
                        help="run one named general scenario and collect its screenshots")
    return parser.parse_args()


def find_adb(explicit):
    if explicit:
        candidate = shutil.which(explicit) or str(Path(explicit).expanduser().resolve())
        if not Path(candidate).is_file() or not os.access(candidate, os.X_OK):
            raise VerificationError("adb is not executable: " + candidate)
        return candidate
    for variable in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        if os.environ.get(variable):
            candidate = Path(os.environ[variable]).expanduser() / "platform-tools" / "adb"
            if candidate.is_file() and os.access(candidate, os.X_OK):
                return str(candidate)
    candidate = shutil.which("adb")
    if not candidate:
        raise VerificationError("Set ANDROID_HOME, put adb on PATH, or pass --adb.")
    return candidate


def run(command, log, timeout=60):
    """Save complete combined output, including partial output on a timeout."""
    try:
        process = subprocess.run(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                 text=True, encoding="utf-8", errors="replace", timeout=timeout)
        output, code, timed_out = process.stdout, process.returncode, False
    except subprocess.TimeoutExpired as error:
        output = error.stdout or ""
        if isinstance(output, bytes):
            output = output.decode("utf-8", errors="replace")
        code, timed_out = None, True
        output += "\nVerification script: command timed out after {} seconds.\n".format(timeout)
    log.write_text(output, encoding="utf-8")
    return code, output, timed_out


def check_apk(path, application_id, test=False):
    path = path.expanduser().resolve()
    if not path.is_file():
        raise VerificationError("APK does not exist; build it first: " + str(path))
    metadata_path = path.parent / "output-metadata.json"
    try:
        metadata = json.loads(metadata_path.read_text(encoding="utf-8"))
        outputs = {element["outputFile"] for element in metadata["elements"]}
    except (OSError, ValueError, KeyError, TypeError) as error:
        raise VerificationError("Cannot validate Gradle APK metadata {}: {}".format(
            metadata_path, error)) from error
    suffix = "debugandroidtest" if test else "debug"
    if (metadata.get("applicationId") != application_id
            or not str(metadata.get("variantName", "")).lower().endswith(suffix)
            or path.name not in outputs):
        raise VerificationError("APK metadata does not match the requested debug package: " + str(path))
    return path


def select_device(adb, serial, output):
    if not serial:
        code, text, timed_out = run([adb, "devices"], output / "devices.log")
        if code != 0 or timed_out:
            raise VerificationError("adb devices failed; see devices.log")
        devices = re.findall(r"^(\S+)\s+device\s*$", text, re.MULTILINE)
        if len(devices) != 1:
            raise VerificationError("Expected one online device; pass --serial. See devices.log")
        serial = devices[0]
    code, text, timed_out = run([adb, "-s", serial, "get-state"], output / "device-state.log")
    lines = [line.strip() for line in text.splitlines() if line.strip()]
    if code != 0 or timed_out or not lines or lines[-1] != "device":
        raise VerificationError("Device is offline or unavailable; see device-state.log")
    return serial


def validate_instrumentation(code, text, timed_out, expected_tests=EXPECTED_TESTS, expected_skipped=0):
    errors = []
    counters = {}
    for name, expected in (("tests", expected_tests), ("passed", expected_tests),
                           ("failures", 0), ("skipped", expected_skipped)):
        matches = re.findall(r"^INSTRUMENTATION_RESULT: " + name + r"=(-?\d+)\s*$",
                             text, re.MULTILINE)
        counters[name] = int(matches[-1]) if matches else None
        if matches != [str(expected)]:
            errors.append("Expected exactly one {}={} final result, got {}".format(
                name, expected, matches or "none"))
    final_codes = re.findall(r"^INSTRUMENTATION_CODE: (-?\d+)\s*$", text, re.MULTILINE)
    if final_codes != ["-1"]:
        errors.append("Expected INSTRUMENTATION_CODE: -1, got " + repr(final_codes))
    failing_statuses = re.findall(r"^INSTRUMENTATION_STATUS_CODE: (-\d+)\s*$", text, re.MULTILINE)
    if failing_statuses:
        errors.append("Instrumentation reported failed status codes: " + ", ".join(failing_statuses))
    if re.search(r"^INSTRUMENTATION_(?:FAILED|ABORTED)|^INSTRUMENTATION_RESULT: (?:shortMsg|longMsg)=",
                 text, re.MULTILINE):
        errors.append("Instrumentation failed, aborted or crashed; see instrumentation.log")
    if timed_out:
        errors.append("Instrumentation timed out")
    elif code != 0:
        errors.append("adb instrumentation exited with code " + str(code))
    return counters, errors


def general_scenarios():
    source = RUNNER_SOURCE.read_text(encoding="utf-8")
    return set(re.findall(r'\bscenario\("([A-Za-z][A-Za-z0-9]*)"', source))


def pull_screenshots(adb_command, application_id, output, require_full_set=True):
    remote = "/sdcard/Android/data/" + application_id + "/files/fixture-screenshots"
    directory = output / "screenshots"
    directory.mkdir(exist_ok=True)
    code, text, timed_out = run(adb_command + ["shell", "ls", "-1", remote],
                                output / "screenshots-list.log")
    if code != 0 or timed_out:
        return [], ["Cannot list fixture screenshots; see screenshots-list.log"]
    names = sorted({name for name in text.splitlines()
                    if re.fullmatch(r"shot-[A-Za-z0-9_-]+\.png", name)})
    collected, errors, logs = [], [], []
    for name in names:
        local_name = name[len("shot-"):]
        code, text, timed_out = run(adb_command + ["pull", remote + "/" + name, str(directory / local_name)],
                                    output / "screenshots-pull-current.log")
        logs.append(name + "\n" + text)
        if code == 0 and not timed_out and (directory / local_name).is_file():
            collected.append(local_name)
        else:
            errors.append("Failed to pull screenshot: " + local_name)
    (output / "screenshots-pull.log").write_text("\n".join(logs), encoding="utf-8")
    (output / "screenshots-pull-current.log").unlink(missing_ok=True)
    missing = sorted(EXPECTED_SCREENSHOTS - set(collected)) if require_full_set else []
    if missing:
        errors.append("Missing expected screenshots: " + ", ".join(missing))
    return collected, errors


def main():
    args = arguments()
    expected_total = 1 if args.only_scenario is not None else EXPECTED_TESTS
    retry_scenario = args.only_scenario is not None and (
        "retry" in args.only_scenario.lower()
        or args.only_scenario == "incomingFailureKeepsOriginalAndShowsBriefStatus")
    if args.skip_retry and args.only_scenario is not None:
        expected_skipped = 1 if retry_scenario else 0
    else:
        expected_skipped = RETRY_TESTS if args.skip_retry else 0
    expected_tests = expected_total - expected_skipped
    output = args.output.expanduser().resolve()
    output.mkdir(parents=True, exist_ok=True)
    started = time.monotonic()
    result = {
        "ok": False,
        "started_at": datetime.now(timezone.utc).isoformat(),
        "application_id": args.application_id,
        "expected_tests": expected_tests,
        "expected_skipped": expected_skipped,
        "skip_retry": args.skip_retry,
        "only_scenario": args.only_scenario,
        "errors": [],
        "screenshots": [],
    }
    adb_command = None
    instrumentation_started = False
    try:
        if args.only_scenario is not None:
            if not re.fullmatch(r"[A-Za-z][A-Za-z0-9]*", args.only_scenario):
                raise VerificationError("--only-scenario must be a registered general scenario name")
            scenarios = general_scenarios()
            if args.only_scenario not in scenarios:
                raise VerificationError("Unknown --only-scenario {!r}. Choose a registered general scenario.".format(
                    args.only_scenario))
        if not re.fullmatch(re.escape(BASE_APPLICATION_ID) + r"\.[A-Za-z_][A-Za-z0-9_]*(?:\.[A-Za-z_][A-Za-z0-9_]*)*",
                            args.application_id):
            raise VerificationError("--application-id must use the module's application ID with an independent suffix")
        if args.timeout <= 0:
            raise VerificationError("--timeout must be positive")
        app_apk = check_apk(args.debug_apk, args.application_id)
        test_apk = check_apk(args.test_apk, args.application_id + ".test", test=True)
        adb = find_adb(args.adb)
        serial = select_device(adb, args.serial, output)
        result.update(serial=serial, debug_apk=str(app_apk), test_apk=str(test_apk))
        adb_command = [adb, "-s", serial]
        for name, apk in (("debug", app_apk), ("androidTest", test_apk)):
            print("Installing {} APK on {}...".format(name, serial), flush=True)
            code, text, timed_out = run(adb_command + ["install", "-r", "-t", str(apk)],
                                        output / ("install-" + name + ".log"), timeout=120)
            if code != 0 or timed_out or not re.search(r"^Success\s*$", text, re.MULTILINE):
                raise VerificationError("{} APK installation failed; see install-{}.log".format(name, name))
        print("Running {} Android scenarios ({} skipped)...".format(expected_tests, expected_skipped), flush=True)
        instrumentation_started = True
        command = adb_command + ["shell", "am", "instrument", "-w", "-r"]
        if args.skip_retry:
            command += ["-e", "skipRetry", "true"]
        if args.only_scenario is not None:
            command += ["-e", "onlyScenario", args.only_scenario]
        command += [args.application_id + ".test/" + RUNNER]
        code, text, timed_out = run(command,
                                    output / "instrumentation.log", timeout=args.timeout)
        counters, errors = validate_instrumentation(code, text, timed_out, expected_tests, expected_skipped)
        result.update(counters=counters, instrumentation_exit_code=code,
                      instrumentation_timed_out=timed_out)
        result["errors"].extend(errors)
    except (VerificationError, OSError, ValueError) as error:
        result["errors"].append(str(error))
    except KeyboardInterrupt:
        result["errors"].append("Verification interrupted")
    finally:
        if instrumentation_started and adb_command and "counters" in result:
            try:
                screenshots, errors = pull_screenshots(
                    adb_command, args.application_id, output,
                    require_full_set=args.only_scenario is None)
                result["screenshots"] = screenshots
                result["errors"].extend(errors)
            except OSError as error:
                result["errors"].append("Screenshot collection failed: " + str(error))
        result["elapsed_seconds"] = round(time.monotonic() - started, 2)
        result["ok"] = not result["errors"]
        (output / "result.json").write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n",
                                             encoding="utf-8")
    if result["ok"]:
        print("PASS: {} passed, 0 failed, {} skipped; {} screenshots collected.".format(
            result["counters"]["passed"], result["counters"]["skipped"], len(result["screenshots"])))
    else:
        for error in result["errors"]:
            print("FAIL: " + error, file=sys.stderr)
    print("Evidence: " + str(output))
    return 0 if result["ok"] else 1


if __name__ == "__main__":
    try:
        sys.exit(main())
    except OSError as error:
        print("FAIL: " + str(error), file=sys.stderr)
        sys.exit(1)
