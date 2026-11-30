"""Cold-restart the offline outbox on the SSD integration's disposable Android emulator."""
import argparse
from pathlib import Path
import queue
import re
import subprocess
import sys
import threading
import uuid

# Also works with Python -I (which omits this script's directory).
sys.path.insert(0, str(Path(__file__).resolve().parent))
from verify_replica_backup import AVD, PACKAGE, RUNNER, SERIAL, remove_fixture_user, run, wait_for, wait_for_foreground


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sdk", type=Path, required=True)
    parser.add_argument("--avd-home", type=Path, required=True)
    parser.add_argument("--history", action="store_true", help="Verify partial history and lost acknowledgements in three processes")
    args = parser.parse_args()
    audit = Path(__file__).resolve().parents[3]
    avds = args.avd_home.resolve(strict=True)
    target = (avds / "medos_parity.avd").resolve(strict=True)
    if (audit.drive.upper() != "F:" or avds != (audit / "android-avd").resolve(strict=True)
            or "path=" + str(target) not in (avds / (AVD + ".ini")).read_text().splitlines()):
        raise RuntimeError("Unexpected SSD fixture path")
    live = dict(line.strip().split(" = ", 1) for line in (target / "hardware-qemu.ini").read_text().splitlines() if " = " in line)
    for key in ("disk.dataPartition.path", "disk.cachePartition.path"):
        if Path(live[key]).resolve(strict=True).parent != target:
            raise RuntimeError("Unexpected running emulator image path")
    adb = str(args.sdk / "platform-tools/adb.exe")
    inventory = [line.split() for line in run(adb, "devices").splitlines()[1:] if line.strip()]
    if inventory != [[SERIAL, "device"]]:
        raise RuntimeError("Expected only the named disposable emulator")
    def device(*cmd, **opts):
        return run(adb, "-s", SERIAL, *cmd, **opts)
    def shell(*cmd, **opts):
        return device("shell", *cmd, **opts)
    if device("emu", "avd", "name").splitlines()[0] != AVD or shell("getprop", "sys.boot_completed") != "1":
        raise RuntimeError("Expected the booted audit fixture")
    previous = shell("am", "get-current-user")
    if previous != "0":
        raise RuntimeError("Unexpected initial foreground user")
    root = Path(__file__).resolve().parents[1] / "app/build/outputs/apk"
    for apk in ("debug/app-debug.apk", "androidTest/debug/app-debug-androidTest.apk"):
        device("install", "-r", "-t", str(root / apk))
    nonce = uuid.uuid4().hex
    name = "MedOS-replica-" + nonce
    created = re.fullmatch(r"Success: created user id (\d+)", shell("pm", "create-user", name))
    if not created or int(created[1]) < 10:
        raise RuntimeError("Fixture user was not created")
    uid = created[1]
    def stage(which):
        return ["am", "instrument", "--user", uid, "-w", "-r", "-e", "class",
                PACKAGE + (".data.HighlightHistoryRestartAndroidTest" if args.history else ".data.HighlightRestartAndroidTest"),
                "-e", "outboxStage", which,
                "-e", "nonce", nonce, "-e", "user", uid, RUNNER]
    def app_pids():
        rows = shell("ps", "-A", "-o", "USER,PID,NAME", quiet=True)
        return {pid for owner, pid, package in (row.split() for row in rows.splitlines() if len(row.split()) == 3)
                if package == PACKAGE and re.fullmatch(rf"u{uid}_a\d+", owner)}
    try:
        for package in ("com.google.android.gms", "com.android.vending"):
            if "package:" + package in shell("pm", "list", "packages", "--user", uid, package).splitlines():
                if "disabled-user" not in shell("pm", "disable-user", "--user", uid, package):
                    raise RuntimeError("Could not isolate generated user's provisioning")
        shell("am", "start-user", "-w", uid)
        shell("settings", "--user", uid, "put", "secure", "user_setup_complete", "1")
        shell("am", "switch-user", uid)
        wait_for_foreground(shell, uid)
        wait_for(lambda: "RUNNING_UNLOCKED" in shell("am", "get-started-user-state", uid, quiet=True),
                 "generated user credential-encrypted storage")
        for package in (PACKAGE, PACKAGE + ".test"):
            shell("cmd", "package", "install-existing", "--user", uid, package)
        def kill_committed(phase, marker):
            proc = subprocess.Popen([adb, "-s", SERIAL, "shell", *stage(phase)],
                                    stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, errors="replace")
            messages = queue.Queue()
            def collect():
                for line in proc.stdout:
                    messages.put(line.strip())
                messages.put(None)
            threading.Thread(target=collect, daemon=True).start()
            try:
                while True:
                    line = messages.get(timeout=120)
                    if line is None:
                        raise RuntimeError("Seed exited before the committed barrier")
                    match = re.fullmatch(rf"INSTRUMENTATION_STATUS: {marker}={nonce}-(\d+)-([0-9a-f]{{64}})", line)
                    if match:
                        break
                    print(line, flush=True)
                pid, digest = match.groups()
                if app_pids() != {pid} or name not in shell("pm", "list", "users"):
                    raise RuntimeError("Unexpected process or fixture user at barrier")
                print(f"Committed {phase} barrier nonce={nonce} pid={pid} digest={digest}", flush=True)
                shell("am", "force-stop", "--user", uid, PACKAGE)
                proc.wait(timeout=30)
                wait_for(lambda: pid not in shell("ps", "-A", "-o", "PID", quiet=True).split(),
                         "old fixture process exit")
                print(f"Verified exit of {phase} pid={pid}", flush=True)
            finally:
                if proc.poll() is None:
                    proc.kill()
                    proc.wait()
            return pid, digest
        pid, digest = kill_committed("seed", "outbox_ready")
        if args.history:
            first_pid = pid
            pid, digest = kill_committed("resume", "history_pending")
            if first_pid == pid:
                raise RuntimeError("Expected a distinct history process")
        verified = shell(*stage("verify"))
        reopened = re.search(rf"INSTRUMENTATION_STATUS: outbox_reopened={nonce}-(\d+)-{digest}", verified)
        if (not reopened or reopened[1] == pid or (args.history and reopened[1] == first_pid)
                or "OK (1 test)" not in verified):
            raise RuntimeError("Fresh-process outbox verification failed")
        print(f"Verified cold reopen pid={reopened[1]} history={args.history}", flush=True)
    finally:
        remove_fixture_user(shell, uid, name, previous)


if __name__ == "__main__":
    main()
