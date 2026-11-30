"""Exercise Android's full-backup transport on the named disposable SSD emulator only."""
import argparse
from pathlib import Path
import queue
import re
import subprocess
import sys
import tempfile
import threading
import time
import uuid

SERIAL = "emulator-5580"
AVD = "medos_parity_20261119"
PACKAGE = "com.example.myapplication"
RUNNER = PACKAGE + ".test/androidx.test.runner.AndroidJUnitRunner"
CLASS = PACKAGE + ".data.CompanionStoreBackupAndroidTest"
LOCAL = "com.android.localtransport/.LocalTransport"


def run(*args, timeout=90, quiet=False, input_text=None):
    process = subprocess.run(args, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                             input=input_text, encoding="utf-8", errors="replace", timeout=timeout, check=False)
    if not quiet:
        print(process.stdout.strip(), flush=True)
    if process.returncode:
        raise RuntimeError(f"Command exited {process.returncode}: {args}")
    return process.stdout.strip()


def wait_for(check, description, seconds=60):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        if check():
            return
        time.sleep(1)
    raise RuntimeError("Timed out waiting for " + description)


def wait_for_foreground(shell, uid):
    def settled():
        state = shell("dumpsys", "activity", "users", quiet=True)
        # am get-current-user can return the requested target before UserManager
        # has switched. USER_NULL (-10000) means no switch target is pending.
        return (re.search(rf"^\s*mCurrentUserId:\s*{uid}\s*$", state, re.MULTILINE)
                and re.search(r"^\s*mTargetUserId:\s*-10000\s*$", state, re.MULTILINE))
    wait_for(settled, f"settled foreground user {uid}")


def remove_fixture_user(shell, uid, name, previous):
    if not uid.isdecimal() or int(uid) < 10 or previous != "0" or not re.fullmatch(r"MedOS-replica-[0-9a-f]{32}", name):
        raise RuntimeError("Unexpected fixture cleanup target")
    marker = rf"UserInfo\{{{uid}:{re.escape(name)}:"
    if not re.search(marker, shell("pm", "list", "users")):
        return
    if shell("am", "get-current-user") != previous:
        shell("am", "switch-user", previous)
    wait_for_foreground(shell, previous)
    shell("am", "stop-user", "-w", "-f", uid)
    result = shell("pm", "remove-user", "--wait", uid)
    if "Success" not in result or re.search(marker, shell("pm", "list", "users")):
        raise RuntimeError("Synthetic Android user cleanup failed")


def fixture_exit_diagnostics(shell, uid, name, since):
    """Emit only fixture process IDs, lifecycle types and numeric exit reasons."""
    if (not uid.isdecimal() or int(uid) < 10 or not re.fullmatch(r"MedOS-replica-[0-9a-f]{32}", name)
            or not re.search(rf"UserInfo\{{{uid}:{re.escape(name)}:", shell("pm", "list", "users", quiet=True))):
        raise RuntimeError("Unexpected diagnostic user")
    rows = shell("logcat", "-b", "events", "-d", "-v", "epoch", "-T", since,
                 "am_proc_start:I", "am_proc_died:I", "am_kill:I", "am_anr:I", "am_crash:I", "*:S", quiet=True)
    seen = set()
    for line in rows.splitlines():
        event = re.search(r"\b(am_proc_start|am_proc_died|am_kill|am_anr|am_crash)\s*:\s*\[([^\]]*)", line)
        if not event:
            continue
        fields = [item.strip() for item in event[2].split(",")]
        slot = 3 if event[1] == "am_proc_start" else 2
        if len(fields) <= slot or fields[0] != uid or fields[slot] != PACKAGE or not fields[1].isdecimal():
            continue
        pid = fields[1]
        seen.add(pid)
        category = "unspecified"
        for pattern, label in (("attach|start timeout", "startup_timeout"), ("anr|not responding", "anr"),
                               ("low memory|lmkd", "low_memory"), ("native crash", "native_crash")):
            if re.search(pattern, event[2], re.I):
                category = label
                break
        print(f"Fixture lifecycle type={event[1]} pid={pid} category={category}", flush=True)
    exits = shell("dumpsys", "activity", "exit-info", PACKAGE, quiet=True)
    count = 0
    for record in re.split(r"ApplicationExitInfo\s+#\d+:", exits)[1:]:
        pid = re.search(r"\bpid=(\d+)\b", record)
        reason = re.search(r"\breason=(\d+)\b", record)
        subreason = re.search(r"\bsubreason=(\d+)\b", record)
        if pid and pid[1] in seen and reason:
            print(f"Fixture exit pid={pid[1]} reason_code={reason[1]} "
                  f"subreason_code={subreason[1] if subreason else 'unreported'}", flush=True)
            count += 1
    print(f"Fixture diagnostic pids={len(seen)} matched_exits={count}", flush=True)


def main():
    parser = argparse.ArgumentParser(__doc__)
    parser.add_argument("--sdk", type=Path, required=True)
    parser.add_argument("--avd-home", type=Path, required=True)
    args = parser.parse_args()
    directory = args.avd_home.resolve(strict=True)
    expected = (directory / "medos_parity.avd").resolve(strict=True)
    locator = (directory / (AVD + ".ini")).read_text().splitlines()
    if expected.drive.upper() != "F:" or ("path=" + str(expected)) not in locator:
        raise RuntimeError("SSD AVD path mismatch")
    adb = str(args.sdk / "platform-tools" / "adb.exe")
    devices = run(adb, "devices").splitlines()[1:]
    if [x.split() for x in devices if x.strip()] != [[SERIAL, "device"]]:
        raise RuntimeError("Expected the sole verified disposable device")
    def device(*cmd, **kwargs):
        return run(adb, "-s", SERIAL, *cmd, **kwargs)
    def shell(*cmd, **kwargs):
        return device("shell", *cmd, **kwargs)

    if device("emu", "avd", "name").splitlines()[0] != AVD or shell("getprop", "sys.boot_completed") != "1":
        raise RuntimeError("Disposable AVD is unavailable")
    previous_user = shell("am", "get-current-user")
    if previous_user != "0":
        raise RuntimeError("Expected the disposable emulator's initial foreground user")
    root = Path(__file__).resolve().parents[1] / "app/build/outputs/apk"
    device("install", "-r", "-t", str(root / "debug/app-debug.apk"))
    device("install", "-r", "-t", str(root / "androidTest/debug/app-debug-androidTest.apk"))

    tag = uuid.uuid4().hex
    # Same pairing-only service as the existing live Android TLS fixture. All its state is disposable.
    sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "app/backend"))
    from companion_identity import CompanionIdentity
    from companion_server import CompanionServer
    tmp_parent = (directory.parent / "test-tmp").resolve(strict=True)
    if tmp_parent.drive.upper() != "F:":
        raise RuntimeError("Pairing fixture requires SSD test-tmp")
    user_name = "MedOS-replica-" + tag
    created = shell("pm", "create-user", user_name)
    match = re.fullmatch(r"Success: created user id (\d+)", created)
    if not match or int(match[1]) < 10:
        raise RuntimeError("Could not create an isolated Android fixture user")
    uid = match[1]
    def bmgr(*cmd, **kwargs):
        return shell("bmgr", "--user", uid, *cmd, **kwargs)
    def stage_args(stage):
        return ["am", "instrument", "--user", uid, "-w", "-r", "-e", "class", CLASS,
                "-e", "replicaBackupStage", stage, "-e", "replicaFixture", tag, RUNNER]

    def start_without_opening_replica():
        # The default stage skips before reading credentials or opening any database.
        result = shell("am", "instrument", "--user", uid, "-w", "-e", "class", CLASS, RUNNER)
        if "OK (1 test)" not in result:
            raise RuntimeError("Could not start the synthetic app")

    def kill_at_barrier(stage, barrier):
        since = shell("date", "+%s", quiet=True) + ".000"
        process = subprocess.Popen([adb, "-s", SERIAL, "shell", *stage_args(stage)],
                                   stdout=subprocess.PIPE, stderr=subprocess.STDOUT, encoding="utf-8", errors="replace")
        messages = queue.Queue()
        def collect():
            for line in process.stdout:
                messages.put(line.strip())
            messages.put(None)
        threading.Thread(target=collect, daemon=True).start()
        try:
            while True:
                line = messages.get(timeout=90)
                if line is None:
                    raise RuntimeError("Instrumentation ended before the storage barrier")
                print(line, flush=True)
                if line == f"INSTRUMENTATION_STATUS: replica_barrier={barrier}_{tag}":
                    break
            rows = shell("ps", "-A", "-o", "USER,PID,NAME", quiet=True)
            pids = [parts[1] for line in rows.splitlines() if len(parts := line.split()) == 3
                    and re.fullmatch(rf"u{uid}_a\d+", parts[0]) and parts[1].isdecimal() and parts[2] == PACKAGE]
            if len(pids) != 1 or shell("am", "get-current-user", quiet=True) != uid:
                raise RuntimeError("Unexpected generated user or process at backup barrier")
            shell("am", "force-stop", "--user", uid, PACKAGE)
            process.wait(timeout=30)
            wait_for(lambda: pids[0] not in shell("ps", "-A", "-o", "PID", quiet=True).split(),
                     "fixture backup process exit")
            print(f"Fixture process terminated at {barrier} pid={pids[0]}", flush=True)
        except (RuntimeError, queue.Empty, subprocess.TimeoutExpired):
            try:
                fixture_exit_diagnostics(shell, uid, user_name, since)
            except Exception as diagnostic_error:
                print(f"Fixture diagnostics unavailable ({type(diagnostic_error).__name__})", flush=True)
            raise
        finally:
            if process.poll() is None:
                process.kill()
                process.wait()

    fixture = tempfile.TemporaryDirectory(prefix="replica-pairing-", dir=tmp_parent)
    server = None
    def invite(owner):
        # The one-time code reaches only this synthetic user's private cache via stdin.
        destination = f"cache/replica-{tag}-{owner}"
        shell(f"run-as {PACKAGE} --user {uid} sh -c 'mkdir -p cache && cat > {destination}'",
              input_text=server.invite(owner, "10.0.2.2"))
    try:
        fixture_path = Path(fixture.name)
        identity = CompanionIdentity(fixture_path / "identity.sqlite",
            owner_exists=lambda name: name in {"fixture@medos", "other-fixture@medos"})
        server = CompanionServer(identity, fixture_path / "tls", host="127.0.0.1", port=0)
        server.start()
        # This driver uses Android LocalTransport. Play provisioning in a new user
        # competes with the OS agent's short bind deadline on the small emulator.
        for package in ("com.google.android.gms", "com.android.vending"):
            if "package:" + package in shell("pm", "list", "packages", "--user", uid, package).splitlines():
                result = shell("pm", "disable-user", "--user", uid, package)
                if "disabled-user" not in result:
                    raise RuntimeError("Could not isolate the synthetic user's Play provisioning")
        shell("am", "start-user", "-w", uid)
        shell("settings", "--user", uid, "put", "secure", "user_setup_complete", "1")
        # A background secondary user's cold backup-agent process can miss Android's
        # 10-second bind deadline. Exercise the normal foreground user's local backup.
        shell("am", "switch-user", uid)
        wait_for_foreground(shell, uid)
        for package in (PACKAGE, PACKAGE + ".test"):
            shell("cmd", "package", "install-existing", "--user", uid, package)
        bmgr("activate", "true")
        wait_for(lambda: LOCAL in bmgr("list", "transports", quiet=True), "local full-backup transport")
        bmgr("enable", "true")
        bmgr("transport", LOCAL)
        if "* " + LOCAL not in bmgr("list", "transports"):
            raise RuntimeError("Local transport was not selected")

        invite("fixture@medos")
        kill_at_barrier('initialize', 'INIT_READY')
        kill_at_barrier('seed', 'WAL_READY')
        # Running a benign test restarts the app after force-stop without opening the replica.
        # The package must be active for Backup Manager admission. The test's default stage skips.
        start_without_opening_replica()
        backup = bmgr("backupnow", PACKAGE, timeout=180)
        if not re.search(r"Package " + re.escape(PACKAGE) + r" with result: Success", backup):
            raise RuntimeError("Full backup was not successful")
        datasets = bmgr("list", "sets")
        tokens = re.findall(r"^\s*([a-fA-F0-9]+)\s*:", datasets, re.MULTILINE)
        if len(tokens) != 1:
            raise RuntimeError("Expected exactly one isolated restore dataset")
        # Backup Manager can report overall success even when it timed out binding
        # this package's agent. Retry that specific pre-delivery failure once.
        for attempt in range(2):
            if user_name not in shell("pm", "list", "users") or shell("pm", "clear", "--user", uid, PACKAGE) != "Success":
                raise RuntimeError("Could not establish clean credential-free restore target")
            since = shell("date", "+%s.%N", quiet=True)
            restored = bmgr("restore", tokens[0], PACKAGE, timeout=180)
            if "restoreFinished: 0" not in restored:
                raise RuntimeError("Android did not complete the restore")
            warnings = device("logcat", "-d", "-T", since, "-s", "BackupManagerService:W", quiet=True)
            agent_timeout = rf"\[UserID:{uid}\] Timeout waiting for agent ApplicationInfo\{{[^}}]* {re.escape(PACKAGE)}\}}"
            if not re.search(agent_timeout, warnings):
                break
            if attempt == 1:
                raise RuntimeError("Android twice timed out before binding this fixture's restore agent")
            print("Android timed out binding the fixture restore agent; retrying the OS restore", flush=True)
        shell("am", "force-stop", "--user", uid, PACKAGE)
        invite("other-fixture@medos")
        invite("fixture@medos")
        verified = shell(*stage_args("restore"))
        if "OK (1 test)" not in verified:
            raise RuntimeError("Restored sidecar or pairing assertions failed")
        if len(identity.devices("fixture@medos")) != 2 or len(identity.devices("other-fixture@medos")) != 1:
            raise RuntimeError("The pairing fixture did not observe the original and replacement devices")
        print("Pinned TLS verified two original-account device pairings and one other-account pairing", flush=True)
    finally:
        if server is not None:
            server.stop()
        fixture.cleanup()
        remove_fixture_user(shell, uid, user_name, previous_user)


if __name__ == "__main__":
    main()
