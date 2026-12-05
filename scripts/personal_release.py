#!/usr/bin/env python3
"""Build and deliver verified personal BiliPai releases from a detached worktree."""

import argparse
import contextlib
import datetime as dt
import fcntl
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import signal
import subprocess
import sys
import tempfile
import urllib.request
import xml.etree.ElementTree as ET
from zipfile import ZipFile


REPO = "yyangfly/BiliPai"
UPSTREAM = "jay3-yy/BiliPai"
PACKAGE = "com.android.purebilibili.debug"
CUSTOM_REF = "refs/heads/feature/agent-filter"
VERIFIED_REF = "refs/heads/personal-verified"
PUBLISH_REF = "refs/heads/personal-releases"
UPSTREAM_TAG = re.compile(r"v\d+\.\d+\.\d+")
RELEASE_TAG = re.compile(r"personal-([1-9]\d*)")
APP_PACKAGE = "com.android.purebilibili"
CORE_TESTS = {
    "data.repository": (
        "AiReplyFilterTest", "AgentAvatarMatcherTest", "CommentReplyPreviewTest",
        "GoodsReplyFilterTest", "MobileCommentPaginationTest", "RepeatedReplyDetectorTest",
    ),
    "core.store": ("AgentFilterStoreTest",),
}
APP_TESTS = {
    "core.filter": ("AgentAvatarScanQueueTest",),
    "core.store": ("AppUpdatePreferencesTest",),
    "feature.comment": ("CommentPagingSessionTest",),
    "feature.settings": ("PersonalAppUpdateTest",),
    "feature.video.viewmodel": ("ReplyListProjectionTest",),
}
REQUIRED_HOOKS = {
    "app/src/main/java/com/android/purebilibili/feature/video/viewmodel/CommentContentProjection.kt":
        ("filteredComments", "filteredSubReplies", "avatarMatchedAuthors"),
    "app/src/main/java/com/android/purebilibili/feature/settings/screen/AgentFilterSettingsScreen.kt":
        ("AgentFilterStrength.entries", "agent_filter_strength"),
    "core-data/src/main/java/com/android/purebilibili/data/repository/GoodsReplyFilter.kt":
        ("WHALE_MAID_AVATAR", "aiReplyAllowedMids"),
    "app/src/main/java/com/android/purebilibili/feature/settings/update/PersonalAppUpdatePolicy.kt":
        (PACKAGE, REPO),
}


class ReleaseError(Exception):
    pass


class MergeConflict(ReleaseError):
    def __init__(self, checkout):
        super().__init__(f"Merge conflict requires review in {checkout}")
        self.checkout = checkout


def run(args, cwd=None, env=None, capture=True, timeout=120):
    return subprocess.run(
        args, cwd=cwd, env=env, check=True, text=True, timeout=timeout,
        stdout=subprocess.PIPE if capture else None,
    ).stdout


def git(repo, *args, capture=True):
    env = {**os.environ, "GIT_TERMINAL_PROMPT": "0"}
    for key in ("GIT_DIR", "GIT_WORK_TREE", "GIT_INDEX_FILE"):
        env.pop(key, None)
    return run(["git", "-C", str(repo), *args], env=env, capture=capture)


def read_state(state_dir):
    path = state_dir / "state.json"
    return json.loads(path.read_text()) if path.exists() else {}


def write_json(path, data):
    with tempfile.NamedTemporaryFile(mode="w", dir=path.parent, delete=False) as out:
        name = out.name
        json.dump(data, out, ensure_ascii=False, indent=2)
        out.write("\n")
        out.flush()
        os.fsync(out.fileno())
    os.replace(name, path)


@contextlib.contextmanager
def release_lock(state_dir):
    state_dir.mkdir(parents=True, exist_ok=True, mode=0o700)
    with (state_dir / "lock").open("a") as out:
        try:
            fcntl.flock(out, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError as error:
            raise ReleaseError("Another personal update task is running") from error
        yield


def github_json(path):
    request = urllib.request.Request(
        f"https://api.github.com/{path}", headers={"User-Agent": "BiliPai-personal-release"},
    )
    with urllib.request.urlopen(request, timeout=20) as response:
        return json.load(response)


def upstream_version(tag):
    return tuple(map(int, tag.removeprefix("v").split(".")))


def check_upstream(state_dir, state):
    release = github_json(f"repos/{UPSTREAM}/releases/latest")
    tag = release.get("tag_name", "")
    if not UPSTREAM_TAG.fullmatch(tag) or release.get("draft") or release.get("prerelease"):
        raise ReleaseError("Upstream did not return a supported stable release")
    built_tag = state.get("ready", {}).get("upstreamTag")
    known_tag = state.get("pendingTag") or built_tag
    if known_tag and upstream_version(tag) < upstream_version(known_tag):
        print(f"Kept newer upstream {known_tag}; current release listing shows {tag}")
        return
    if built_tag == tag:
        print(f"{tag} has already been built")
        return
    if state.get("pendingTag") == tag:
        print(f"{tag} is already queued")
        return
    state["pendingTag"] = tag
    state.pop("mergeConflict", None)
    write_json(state_dir / "state.json", state)
    print(f"Queued upstream {tag}")


def sdk_paths():
    sdk = Path(os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
               or Path.home() / "Android" / "Sdk").expanduser().resolve()
    tools = sorted(
        (p for p in (sdk / "build-tools").glob("*")
         if (p / "aapt2").is_file() and (p / "apksigner").is_file() and re.fullmatch(r"[\d.]+", p.name)),
        key=lambda p: tuple(map(int, p.name.split("."))),
    )
    if not tools:
        raise ReleaseError("Android SDK build-tools with aapt2 and apksigner are required")
    return sdk, tools[-1]


def build_environment(sdk):
    env = os.environ.copy()
    for key in ("GH_TOKEN", "GITHUB_TOKEN", "BILI_RELEASE_STORE_FILE", "BILI_RELEASE_STORE_PASSWORD",
                "BILI_RELEASE_KEY_ALIAS", "BILI_RELEASE_KEY_PASSWORD"):
        env.pop(key, None)
    if not env.get("JAVA_HOME"):
        for release in sorted((Path.home() / ".gradle/jdks").glob("*/release")):
            if re.search(r'^JAVA_VERSION="21(?:[."+-])', release.read_text(), re.MULTILINE):
                env["JAVA_HOME"] = str(release.parent)
                break
    env["ANDROID_HOME"] = str(sdk)
    env["ANDROID_SDK_ROOT"] = str(sdk)
    return env


def inspect_apk(apk, tools, env):
    badging = run([str(tools / "aapt2"), "dump", "badging", str(apk)], env=env)
    fields = re.search(r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", badging, re.MULTILINE)
    if fields is None or fields[1] != PACKAGE:
        raise ReleaseError(f"Unexpected personal APK package in {apk}")
    signing = run([str(tools / "apksigner"), "verify", "--print-certs", str(apk)], env=env)
    certs = sorted(re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([a-fA-F0-9]{64})$", signing, re.MULTILINE))
    if not certs:
        raise ReleaseError("No verified APK signing certificates")
    return {
        "versionCode": int(fields[2]), "versionName": fields[3],
        "certificates": certs, "debuggable": "application-debuggable" in badging,
    }


def sha256(path):
    with path.open("rb") as file:
        return hashlib.file_digest(file, "sha256").hexdigest()


def initialize(state_dir, state, reference):
    sdk, tools = sdk_paths()
    info = inspect_apk(reference.resolve(), tools, build_environment(sdk))
    if state and state.get("certificates") != info["certificates"]:
        raise ReleaseError("Reference APK uses a different signing certificate")
    state["certificates"] = info["certificates"]
    state["referenceVersionCode"] = max(info["versionCode"], state.get("referenceVersionCode", 0))
    write_json(state_dir / "state.json", state)
    print(f"Recorded signed reference version {info['versionCode']}")


def next_version_code(state, upstream_code):
    releases = github_json(f"repos/{REPO}/releases?per_page=30")
    published_codes = [
        int(match[1]) for release in releases
        if not release.get("draft") and not release.get("prerelease")
        if (match := RELEASE_TAG.fullmatch(release.get("tag_name", ""))) is not None
    ]
    previous = max(state["referenceVersionCode"], state.get("ready", {}).get("versionCode", 0),
                   *published_codes)
    return max(previous + 1, upstream_code)


def nightly_deadline(now, manual):
    if manual:
        return None
    start = now.replace(hour=0, minute=30, second=0, microsecond=0)
    end = now.replace(hour=6, minute=0, second=0, microsecond=0)
    return end if start <= now < end else None


def run_gradle(checkout, tools_dir, tasks, env, deadline):
    args = [str(checkout / "gradlew"), "--no-daemon", "--no-configuration-cache",
            "--console=plain", "--max-workers=1",
            "-Dorg.gradle.jvmargs=-Xmx6656m -XX:+UseG1GC -XX:ActiveProcessorCount=4 -Dfile.encoding=UTF-8",
            "-Pkotlin.compiler.execution.strategy=in-process", "-Pbili.dev.upgradeDebug=true"]
    with (tools_dir / "gradle.log").open("ab") as out:
        process = subprocess.Popen(args + tasks, cwd=checkout, env=env, stdout=out,
                                   stderr=subprocess.STDOUT, start_new_session=True)
        try:
            while process.poll() is None:
                if deadline and dt.datetime.now().astimezone() >= deadline:
                    raise ReleaseError("Nightly build window ended; the update stays queued")
                try:
                    process.wait(timeout=5)
                except subprocess.TimeoutExpired:
                    pass
            if process.returncode:
                raise ReleaseError(f"Gradle failed ({process.returncode}); see {tools_dir / 'gradle.log'}")
        finally:
            if process.poll() is None:
                os.killpg(process.pid, signal.SIGTERM)
                try:
                    process.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    os.killpg(process.pid, signal.SIGKILL)
                    process.wait()


def test_classes(groups):
    return [f"{APP_PACKAGE}.{group}.{name}" for group, names in groups.items() for name in names]


def verify_test_reports(checkout, module, groups):
    classes = test_classes(groups)
    reports = checkout / module / "build/test-results/testDebugUnitTest"
    for name in classes:
        try:
            root = ET.parse(reports / f"TEST-{name}.xml").getroot()
        except (OSError, ET.ParseError) as error:
            raise ReleaseError(f"Required regression suite {name} did not produce a report") from error
        if int(root.get("tests", "0")) <= int(root.get("skipped", "0")) or any(
            int(root.get(key, "0")) for key in ("failures", "errors")
        ):
            raise ReleaseError(f"Required regression suite {name} did not pass")


def protect_regression_sources(repo, custom_sha, checkout, tools_dir):
    for path, needed in REQUIRED_HOOKS.items():
        source = (checkout / path).read_text()
        if not all(marker in source for marker in needed):
            raise ReleaseError(f"Personal update or Agent filter integration needs review: {path}")

    focused = tools_dir / "focused-app-tests"
    for module, groups in (("core-data", CORE_TESTS), ("app", APP_TESTS)):
        for name in test_classes(groups):
            relative = Path(name.replace(".", "/") + ".kt")
            path = Path(module, "src/test/java", relative)
            trusted = git(repo, "show", f"{custom_sha}:{path}")
            if (checkout / path).read_text() != trusted:
                raise ReleaseError(f"Regression fixture changed during merge: {path}")
            if module == "app":
                copy = focused / relative
                copy.parent.mkdir(parents=True, exist_ok=True)
                copy.write_text(trusted)

    init = tools_dir / "focused-tests.init.gradle"
    init.write_text(f"""
gradle.beforeProject {{ project ->
    if (project.path == ':app') {{
        project.pluginManager.withPlugin('com.android.application') {{
            project.extensions.getByName('androidComponents').finalizeDsl {{ android ->
                def tests = android.sourceSets.getByName('test')
                tests.java.setSrcDirs([])
                tests.kotlin.setSrcDirs([{json.dumps(str(focused))}])
            }}
        }}
        project.tasks.withType(Test).configureEach {{
            systemProperty 'robolectric.dependency.repo.url', 'https://repo.maven.apache.org/maven2'
        }}
    }}
}}
""")
    return init


def merge_candidate(repo, state_dir, tag, custom_sha):
    base = git(repo, "rev-parse", VERIFIED_REF).strip() if has_ref(repo, VERIFIED_REF) else custom_sha
    remote_ref = f"refs/bilipai/upstream/{tag}"
    git(repo, "-c", "credential.helper=", "fetch", "--quiet", "--no-tags", "--no-recurse-submodules",
        f"https://github.com/{UPSTREAM}.git", f"refs/tags/{tag}:{remote_ref}", capture=False)
    upstream_sha = git(repo, "rev-parse", f"{remote_ref}^{{commit}}").strip()
    job = Path(tempfile.mkdtemp(prefix="candidate-", dir=state_dir))
    checkout = job / "source"
    git(repo, "worktree", "add", "--detach", str(checkout), base, capture=False)
    try:
        git(checkout, "-c", "commit.gpgsign=false", "merge", "--no-edit", custom_sha, capture=False)
        git(checkout, "-c", "commit.gpgsign=false", "merge", "--no-edit", upstream_sha, capture=False)
        return checkout, upstream_sha
    except subprocess.CalledProcessError as error:
        if git(checkout, "ls-files", "--unmerged").strip():
            raise MergeConflict(checkout) from error
        print(f"Retained integration worktree for review: {checkout}", file=sys.stderr)
        raise


def has_ref(repo, ref):
    result = subprocess.run(["git", "-C", str(repo), "show-ref", "--verify", "--quiet", ref],
                            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    return result.returncode == 0


def build_pending(repo, state_dir, state, deadline, preview=False, retry_conflict=False):
    tag = state.get("pendingTag", "")
    if not tag:
        print("No upstream release is queued")
        return
    if not UPSTREAM_TAG.fullmatch(tag):
        raise ReleaseError("Invalid queued upstream tag")
    if not state.get("certificates"):
        raise ReleaseError("Initialize the release state with your installed version's signed APK")
    custom_head = git(repo, "rev-parse", CUSTOM_REF).strip()
    conflict = state.get("mergeConflict", {})
    if (not preview and not retry_conflict and conflict.get("tag") == tag
            and conflict.get("customCommit") == custom_head):
        print(f"Merge stays paused for {tag}; review {conflict['checkout']}")
        return
    sdk, tools = sdk_paths()
    env = build_environment(sdk)
    try:
        checkout, upstream_sha = merge_candidate(repo, state_dir, tag, custom_head)
    except MergeConflict as error:
        state["mergeConflict"] = {"tag": tag, "customCommit": custom_head, "checkout": str(error.checkout)}
        write_json(state_dir / "state.json", state)
        raise
    directory = checkout.parent
    success = False
    try:
        init = protect_regression_sources(repo, custom_head, checkout, directory)
        if preview:
            print(f"Merged {tag} into a temporary worktree and verified the protected regression sources")
            success = True
            return
        version_line = re.search(r"^\s*versionCode\s*=\s*(\d+)\s*$",
                                 (checkout / "app/build.gradle.kts").read_text(), re.MULTILINE)
        if not version_line:
            raise ReleaseError("Review the merged app versionCode configuration")
        code = next_version_code(state, int(version_line[1]))
        release_tag = f"personal-{code}"
        git(checkout, "-c", "commit.gpgsign=false", "commit", "--allow-empty", "-m",
            f"chore(release): personal {code} from {tag} [skip ci]", capture=False)
        commit = git(checkout, "rev-parse", "HEAD").strip()

        print(f"Running regression tests and build in {checkout}; logs: {directory / 'gradle.log'}", flush=True)
        tests = ["-I", str(init)]
        for module, group in (("core-data", CORE_TESTS), ("app", APP_TESTS)):
            tests.append(f":{module}:testDebugUnitTest")
            for name in test_classes(group):
                tests.extend(("--tests", name))
        run_gradle(checkout, directory, tests, env, deadline)
        verify_test_reports(checkout, "core-data", CORE_TESTS)
        verify_test_reports(checkout, "app", APP_TESTS)

        version_args = [f"-Pbili.dev.versionCode={code}", f"-Pbili.build.commitSha={commit}",
                        f"-Pbili.build.gitRef={PUBLISH_REF}",
                        f"-Pbili.build.releaseTag={release_tag}"]
        run_gradle(checkout, directory, [":app:assembleDev", "-x", ":app:lintVitalDev", *version_args], env, deadline)
        run_gradle(checkout, directory, [":app:lintVitalDev", *version_args], env, deadline)
        apks = list((checkout / "app/build/outputs/apk/dev").glob("*.apk"))
        if len(apks) != 1:
            raise ReleaseError("Expected one optimized Dev APK")
        info = inspect_apk(apks[0], tools, env)
        if info["certificates"] != state["certificates"] or info["versionCode"] != code or info["debuggable"]:
            raise ReleaseError("The APK signature, version code or build type does not match the update channel")
        with ZipFile(apks[0]) as archive:
            if "assets/dexopt/baseline.prof" not in archive.namelist():
                raise ReleaseError("The optimized APK is missing its baseline profile")

        ready = state_dir / "ready" / release_tag
        ready.mkdir(parents=True, exist_ok=True)
        apk = ready / f"BiliPai-{tag.removeprefix('v')}-personal-{code}.apk"
        shutil.copyfile(apks[0], apk)
        metadata = {
            "schemaVersion": 1, "appId": PACKAGE, "versionName": info["versionName"], "versionCode": code,
            "gitCommitSha": commit, "gitRef": PUBLISH_REF, "releaseTag": release_tag,
            "upstreamTag": tag, "upstreamCommitSha": upstream_sha,
            "artifacts": [{"name": apk.name, "sha256": sha256(apk), "sizeBytes": apk.stat().st_size}],
        }
        write_json(ready / "build-metadata.json", metadata)
        # Keep the tested commit reachable even after the temporary worktree is removed.
        git(repo, "update-ref", VERIFIED_REF, commit)
        state["ready"] = metadata
        state.pop("pendingTag", None)
        state.pop("mergeConflict", None)
        write_json(state_dir / "state.json", state)
        success = True
        print(f"Verified APK: {apk}")
    finally:
        try:
            git(repo, "worktree", "remove", str(checkout), capture=False)
        except subprocess.CalledProcessError:
            print(f"Preserved worktree with local files: {checkout}", file=sys.stderr)
        if not success:
            print(f"Build is still queued; inspect {directory}", file=sys.stderr)


def require_github_write_access():
    if run(["gh", "api", f"repos/{REPO}", "--jq", ".permissions.push // false"]).strip() != "true":
        raise ReleaseError(f"GitHub CLI write access is required for {REPO}")


def published_release_matches(repo, tag, commit, apk, metadata):
    remote_tag = git(repo, "ls-remote", f"https://github.com/{REPO}.git", f"refs/tags/{tag}").split()
    if not remote_tag or remote_tag[0] != commit:
        return False
    release = github_json(f"repos/{REPO}/releases/tags/{tag}")
    assets = {asset["name"]: asset for asset in release["assets"]}
    artifact = metadata["artifacts"][0]
    remote_apk = assets.get(apk.name, {})
    if remote_apk.get("size") != artifact["sizeBytes"] or remote_apk.get("digest") != f"sha256:{artifact['sha256']}":
        return False
    url = f"https://github.com/{REPO}/releases/download/{tag}/build-metadata.json"
    if assets.get("build-metadata.json", {}).get("browser_download_url") != url:
        return False
    with urllib.request.urlopen(url, timeout=20) as response:
        return json.load(response) == metadata


def publish_ready(repo, state_dir, state):
    metadata = state.get("ready")
    if not metadata:
        raise ReleaseError("There is no verified APK ready to publish")
    tag = metadata["releaseTag"]
    if state.get("publishedTag") == tag:
        print(f"{tag} has already been published")
        return
    commit = metadata["gitCommitSha"]
    ready = state_dir / "ready" / tag
    artifact = metadata["artifacts"][0]
    apk = ready / artifact["name"]
    metadata_path = ready / "build-metadata.json"
    if json.loads(metadata_path.read_text()) != metadata:
        raise ReleaseError("The verified build metadata changed on disk")
    if apk.stat().st_size != artifact["sizeBytes"] or sha256(apk) != artifact["sha256"]:
        raise ReleaseError("The verified APK changed on disk")
    sdk, tools = sdk_paths()
    info = inspect_apk(apk, tools, build_environment(sdk))
    if (info["certificates"] != state["certificates"] or info["versionCode"] != metadata["versionCode"]
            or info["debuggable"]):
        raise ReleaseError("The APK no longer matches the verified release state")
    require_github_write_access()

    remote = f"https://github.com/{REPO}.git"
    existing = subprocess.run(
        ["gh", "release", "view", tag, "--repo", REPO, "--json", "isDraft,targetCommitish"],
        capture_output=True, text=True, timeout=45,
    )
    if existing.returncode and "release not found" not in existing.stderr.lower():
        raise ReleaseError(f"GitHub could not check for an existing release: {existing.stderr.strip()}")
    release = json.loads(existing.stdout) if existing.returncode == 0 else None
    if release and not release["isDraft"]:
        if published_release_matches(repo, tag, commit, apk, metadata):
            state["publishedTag"] = tag
            write_json(state_dir / "state.json", state)
            print(f"Confirmed previously published {tag}")
            return
        raise ReleaseError(f"A different public release already uses {tag}")
    if release and release["targetCommitish"] != commit:
        raise ReleaseError(f"A different draft already uses {tag}")

    # Scoped to this invocation and this HTTPS host. Existing Git credential configuration is untouched.
    git(repo, "-c", "credential.helper=", "-c", "credential.https://github.com.helper=!gh auth git-credential",
        "push", remote, f"{commit}:{PUBLISH_REF}", capture=False)
    if release is None:
        run(["gh", "release", "create", tag, "--repo", REPO, "--draft", "--target", commit,
             "--title", f"BiliPai 定制版 {metadata['versionName']}",
             "--notes", f"已合并上游 {metadata['upstreamTag']}，并通过 AI Agent 过滤回归与发布检查。"],
            capture=False)
    run(["gh", "release", "upload", tag, str(apk), str(metadata_path), "--repo", REPO, "--clobber"],
        capture=False, timeout=240)
    run(["gh", "release", "edit", tag, "--repo", REPO, "--draft=false"], capture=False)
    state["publishedTag"] = tag
    write_json(state_dir / "state.json", state)


def install_timers(repo, state_dir, publishing):
    if not read_state(state_dir).get("certificates"):
        raise ReleaseError("Initialize the script before enabling the timers")
    if publishing:
        require_github_write_access()
    unit_dir = Path(os.environ.get("XDG_CONFIG_HOME", Path.home() / ".config")) / "systemd/user"
    unit_dir.mkdir(parents=True, exist_ok=True)
    script = repo / "scripts/personal_release.py"

    def argument(value):
        return json.dumps(str(value).replace("%", "%%"), ensure_ascii=False)

    prefix = f"/usr/bin/python3 {argument(script)} --repo {argument(repo)} --state {argument(state_dir)}"
    tasks = (
        ("check", "Mon *-*-* 00:15:00", "check"),
        ("nightly", "*-*-* 00:30:00", "run --publish" if publishing else "run"),
    )
    for name, calendar, command in tasks:
        unit = f"bilipai-personal-{name}"
        after = "After=bilipai-personal-check.service\n" if name == "nightly" else ""
        (unit_dir / f"{unit}.service").write_text(
            f"[Unit]\nDescription=BiliPai personal release {name}\n{after}"
            "[Service]\nType=oneshot\nNice=10\nKillMode=control-group\n"
            f"ExecStart={prefix} {command}\n"
        )
        (unit_dir / f"{unit}.timer").write_text(
            "[Unit]\nDescription=BiliPai personal release " + name + "\n"
            f"[Timer]\nOnCalendar={calendar}\nPersistent=true\n"
            "[Install]\nWantedBy=timers.target\n"
        )
    run(["systemctl", "--user", "daemon-reload"], capture=False)
    run(["systemctl", "--user", "enable", "--now", "bilipai-personal-check.timer",
         "bilipai-personal-nightly.timer"], capture=False)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo", type=Path, default=Path(__file__).resolve().parents[1])
    parser.add_argument("--state", type=Path, default=Path(os.environ.get(
        "XDG_STATE_HOME", Path.home() / ".local/state")) / "bilipai-personal-release")
    commands = parser.add_subparsers(dest="command", required=True)
    setup = commands.add_parser("init")
    setup.add_argument("--reference-apk", required=True, type=Path)
    commands.add_parser("check")
    commands.add_parser("status")
    commands.add_parser("preview")
    commands.add_parser("publish")
    nightly = commands.add_parser("run")
    nightly.add_argument("--now", action="store_true", help="Run a manual build outside the nightly window")
    nightly.add_argument("--publish", action="store_true", help=f"Publish verified output to {REPO}")
    timers = commands.add_parser("install-timers")
    timers.add_argument("--publish", action="store_true", help=f"Authorize unattended releases in {REPO}")
    args = parser.parse_args()
    repo = args.repo.resolve()
    state_dir = args.state.resolve()
    try:
        if args.command == "status":
            print(json.dumps(read_state(state_dir), ensure_ascii=False, indent=2))
            return 0
        if args.command == "install-timers":
            install_timers(repo, state_dir, args.publish)
            return 0
        with release_lock(state_dir):
            state = read_state(state_dir)
            if args.command == "init":
                initialize(state_dir, state, args.reference_apk)
            elif args.command == "check":
                check_upstream(state_dir, state)
            elif args.command == "preview":
                build_pending(repo, state_dir, state, None, preview=True)
            elif args.command == "publish":
                publish_ready(repo, state_dir, state)
            elif args.command == "run":
                now = dt.datetime.now().astimezone()
                deadline = nightly_deadline(now, args.now)
                if not args.now and deadline is None:
                    print("Outside 00:30–06:00; queued work will be picked up in the next window")
                    return 0
                build_pending(repo, state_dir, state, deadline, retry_conflict=args.now)
                if args.publish and (deadline is None or dt.datetime.now().astimezone() < deadline):
                    if state.get("ready"):
                        publish_ready(repo, state_dir, state)
        return 0
    except (ReleaseError, OSError, ValueError, subprocess.SubprocessError) as error:
        print(f"Personal release: {error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
