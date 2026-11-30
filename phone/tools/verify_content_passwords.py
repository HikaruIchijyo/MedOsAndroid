"""Exercise frozen debug APKs on the named, disposable SSD Android fixture."""
import argparse
import hashlib
import json
from pathlib import Path
import queue
import re
import subprocess
import sys
import threading
import uuid

sys.path.insert(0, str(Path(__file__).resolve().parent))
from verify_replica_backup import AVD, LOCAL, PACKAGE, RUNNER, SERIAL, remove_fixture_user, wait_for, wait_for_foreground

CLASSES = (
    "data.ContentCredentialsAndroidTest", "data.ProtectedReadersAndroidTest",
    "data.QbankMediaAndroidTest", "ui.ContentPasswordsDialogAndroidTest",
    "data.DataImporterRefreshTest", "data.QbankPersistenceAndroidTest",
    "ui.QbankScreenStateTest", "ui.UtdReaderTest", "ui.AdaptiveAccessibilityTest",
)
PHASE_CLASS = PACKAGE + ".data.ContentRestoreAndroidTest"


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def output(*cmd, timeout=90, **ignored):
    # Runner error text can contain a UI tree. Never print unchecked stdout or stderr.
    proc = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=timeout,
                          encoding="utf-8", errors="replace", check=False)
    require(proc.returncode == 0, "Subprocess failed with exit " + str(proc.returncode))
    return proc.stdout.strip()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--stage", choices=["focused", "restart", "restore"], required=True)
    parser.add_argument("--receipt-sha256", required=True)
    args = parser.parse_args()
    audit = Path(__file__).resolve().parents[3]
    require(str(audit).casefold() == r"F:\MedOS-ReleaseWork\2026-11-18-installer-integration".casefold(), "Unexpected workspace")
    freeze = audit / "android-content-candidate"
    receipt = freeze / "identities.json"
    require(hashlib.sha256(receipt.read_bytes()).hexdigest() == args.receipt_sha256, "Unexpected freeze receipt")
    artifacts = json.loads(receipt.read_text(encoding="utf-8"))["artifacts"]
    expected = {"app-debug.apk": PACKAGE, "app-debug-androidTest.apk": PACKAGE + ".test"}
    require(set(artifacts) == set(expected), "Unexpected APK selection")
    sdk = Path(r"C:\Users\saran\AppData\Local\Android\Sdk")
    adb = str(sdk / "platform-tools/adb.exe")
    avds = audit / "android-avd"
    target = (avds / "medos_parity.avd").resolve(strict=True)
    require(("path=" + str(target)) in (avds / (AVD + ".ini")).read_text().splitlines(), "Unexpected AVD locator")
    require(target.parent == avds and target.drive.upper() == "F:", "Unexpected AVD directory")
    live = dict(line.strip().split(" = ", 1) for line in (target / "hardware-qemu.ini").read_text().splitlines() if " = " in line)
    for key in ("disk.dataPartition.path", "disk.cachePartition.path"):
        require(Path(live[key]).resolve(strict=True).parent == target, "Unexpected live partition")
    guest = "3072" if args.stage == "restore" else "2048"
    require(live.get("hw.ramSize") == guest, "Unexpected guest RAM")
    topology = output("powershell.exe", "-NoProfile", "-Command",
        "$q=@(Get-CimInstance Win32_Process | Where-Object Name -Like 'qemu-system*');"
        "if($q.Count -ne 1 -or $q[0].CommandLine -notmatch '-port\\s+5580(\\s|$)'"
        " -or $q[0].CommandLine -notmatch ('-datadir\\s+\"?'+[regex]::Escape('" + str(target) + "')+'\"?(\\s|$)')"
        " -or $q[0].CommandLine -notmatch '-avd\\s+medos_parity_20261119(\\s|$)'"
        " -or (Get-Process java,ninja,cmake -ErrorAction SilentlyContinue)){exit 2};"
        "if((Get-CimInstance Win32_OperatingSystem).FreePhysicalMemory -lt 768000){exit 3};$q[0].ProcessId")
    require(topology.isdecimal(), "Unexpected guest identity")
    require([l.split() for l in output(adb, "devices").splitlines()[1:] if l.strip()] == [[SERIAL, "device"]], "Unexpected device inventory")
    def device(*cmd, **kw):
        return output(adb, "-s", SERIAL, *cmd, **kw)
    def shell(*cmd, **kw):
        return device("shell", *cmd, **kw)
    require(device("emu", "avd", "name").splitlines()[0] == AVD and shell("getprop", "sys.boot_completed") == "1", "Unexpected emulator")
    previous = shell("am", "get-current-user")
    require(previous == "0" and re.findall(r"UserInfo\{(\d+):", shell("pm", "list", "users")) == ["0"], "Expected only Owner")
    for filename, package in expected.items():
        path = (freeze / filename).resolve(strict=True)
        require(path.parent == freeze and path.stat().st_size < 268435456, "Unexpected APK path")
        with path.open("rb") as apk_stream:
            require(hashlib.file_digest(apk_stream, "sha256").hexdigest() == artifacts[filename], "Frozen APK identity changed")
        badging = output(str(sdk / "build-tools/36.0.0/aapt.exe"), "dump", "badging", str(path))
        require(badging.startswith("package: name='" + package + "' ") and "application-debuggable" in badging.splitlines(), "Unexpected APK package")
    nonce = uuid.uuid4().hex
    name = "MedOS-replica-" + nonce
    match = re.fullmatch(r"Success: created user id (\d+)", shell("pm", "create-user", name))
    require(match is not None and int(match[1]) >= 10, "Synthetic user creation failed")
    uid = match[1]
    def owned():
        return re.search(r"UserInfo\{" + uid + ":" + name + ":", shell("pm", "list", "users")) and shell("am", "get-current-user") == uid
    def stage_args(stage, hold=False):
        return ["am", "instrument", "--user", uid, "-w", "-r", "-e", "class", PHASE_CLASS,
                "-e", "contentStage", stage, "-e", "contentHold", str(hold).lower(),
                "-e", "nonce", nonce, "-e", "user", uid, RUNNER]
    def passed(result, expected_count=None):
        count = re.search(r"^OK \((\d+) tests?\)$", result, re.M)
        require(count and "INSTRUMENTATION_CODE: -1" in result and
                not re.search(r"INSTRUMENTATION_STATUS_CODE: -[1-4]\b|FAILURES|Process crashed|shortMsg=",result),
                "Runner failed, skipped, or ended before JUnit")
        require(expected_count is None or int(count[1]) == expected_count, "Unexpected JUnit count")
        return int(count[1])
    def stage(which):
        result = shell(*stage_args(which), timeout=180)
        passed(result, 1)
        marker = re.search(r"^INSTRUMENTATION_STATUS: content_observed=" + nonce + "-" + which + r"-(\d+)$", result, re.M)
        require(marker is not None, "Missing stage observation")
        print("stage", which, "pid", marker[1], "passed=1", flush=True)
        return marker[1]
    try:
        for package in ("com.google.android.gms", "com.android.vending"):
            if "package:" + package in shell("pm", "list", "packages", "--user", uid, package).splitlines():
                require("disabled-user" in shell("pm", "disable-user", "--user", uid, package), "Unexpected generated-user provisioning")
        shell("am", "start-user", "-w", uid)
        shell("settings", "--user", uid, "put", "secure", "user_setup_complete", "1")
        shell("am", "switch-user", uid)
        wait_for_foreground(shell, uid)
        wait_for(lambda: "RUNNING_UNLOCKED" in shell("am", "get-started-user-state", uid), "synthetic user unlock")
        require(owned(), "Unexpected user before install")
        for filename, package in expected.items():
            require("Success" in device("install", "--user", uid, "-r", "-t", str(freeze / filename)), "Package install failed")
            paths = shell("pm", "path", "--user", uid, package).splitlines()
            require(len(paths) == 1 and re.fullmatch(r"package:/data/app/[A-Za-z0-9_./~+=-]+/base\.apk", paths[0]), "Unexpected installed paths")
            require(shell("sha256sum", paths[0][8:]).split()[0] == artifacts[filename], "Installed digest differs")
        print("verified frozen APKs, serial", SERIAL, "qemu", topology, "guest", guest, "user", uid, flush=True)
        if args.stage == "focused":
            targets = ",".join(PACKAGE + "." + item for item in CLASSES)
            result = shell("am", "instrument", "--user", uid, "-w", "-r", "-e", "class", targets, RUNNER, timeout=1200)
            for cls in CLASSES:
                require("INSTRUMENTATION_STATUS: class=" + PACKAGE + "." + cls in result, "Missing focused class")
            print("focused tests passed", passed(result, 38), flush=True)
        elif args.stage == "restart":
            proc = subprocess.Popen([adb, "-s", SERIAL, "shell", *stage_args("seed", True)],
                                    stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, errors="replace")
            messages = queue.Queue()
            def pump():
                for line in proc.stdout:
                    marker = re.fullmatch(r"INSTRUMENTATION_STATUS: content_observed=" + nonce + r"-seed-(\d+)", line.strip())
                    if marker:
                        messages.put(marker[1])
                messages.put(None)
            threading.Thread(target=pump, daemon=True).start()
            try:
                pid = messages.get(timeout=150)
                require(pid and owned(), "Missing live seed barrier")
                rows = shell("ps","-A","-o","USER,PID,NAME").splitlines()
                require(any(re.fullmatch(r"u" + uid + r"_a\d+\s+" + pid + r"\s+" + re.escape(PACKAGE), x.strip()) for x in rows),
                        "Seed PID is not the generated user's app")
                shell("am","force-stop","--user",uid,PACKAGE)
                proc.wait(timeout=30)
                wait_for(lambda: pid not in shell("ps","-A","-o","PID").split(), "old PID exit")
                reopened = stage("reopen")
                require(reopened != pid and stage("removed") != reopened, "Fresh process identity mismatch")
                print("verified exit", pid, flush=True)
            finally:
                if proc.poll() is None:
                    proc.kill()
                    proc.wait(timeout=20)
        else:
            stage("seed")
            def bmgr(*cmd, **kw):
                return shell("bmgr", "--user", uid, *cmd, **kw)
            bmgr("activate", "true")
            wait_for(lambda: LOCAL in bmgr("list","transports"), "LocalTransport")
            bmgr("enable","true")
            bmgr("transport", LOCAL)
            require("* " + LOCAL in bmgr("list","transports"), "LocalTransport selection failed")
            require("Package " + PACKAGE + " with result: Success" in bmgr("backupnow", PACKAGE, timeout=240), "Backup failed")
            tokens = re.findall(r"^\s*([a-fA-F0-9]+)\s*:", bmgr("list","sets"), re.M)
            require(len(tokens) == 1 and owned(), "Unexpected restore target")
            require(shell("pm","clear","--user",uid,PACKAGE) == "Success", "Synthetic clear failed")
            require("restoreFinished: 0" in bmgr("restore",tokens[0],PACKAGE,timeout=240), "Restore failed")
            stage("restore")
    finally:
        remove_fixture_user(shell, uid, name, previous)


if __name__ == "__main__":
    try:
        main()
    except Exception as exc:
        # Fixed labels and exception types only; never dump fixture text or instrumentation.
        print("fixture failed:", str(exc) if type(exc) is RuntimeError else type(exc).__name__, flush=True)
        sys.exit(1)
