import datetime as dt
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import personal_release as release


class PersonalReleaseTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.state_dir = Path(temporary.name)

    def test_queues_stable_release_and_keeps_newer_pending_release(self):
        state = {"ready": {"upstreamTag": "v0.11.8"}}
        with patch.object(release, "github_json", return_value={"tag_name": "v0.11.10"}):
            release.check_upstream(self.state_dir, state)
        self.assertEqual("v0.11.10", release.read_state(self.state_dir)["pendingTag"])

        with patch.object(release, "github_json", return_value={"tag_name": "v0.11.9"}):
            release.check_upstream(self.state_dir, state)
        self.assertEqual("v0.11.10", release.read_state(self.state_dir)["pendingTag"])

    def test_ignores_a_version_already_built_and_rejects_prerelease(self):
        state = {"ready": {"upstreamTag": "v0.11.8"}}
        with patch.object(release, "github_json", return_value={"tag_name": "v0.11.8"}):
            release.check_upstream(self.state_dir, state)
        self.assertNotIn("pendingTag", state)

        with patch.object(release, "github_json", return_value={"tag_name": "v0.11.9", "prerelease": True}):
            with self.assertRaises(release.ReleaseError):
                release.check_upstream(self.state_dir, state)
        self.assertFalse((self.state_dir / "state.json").exists())

    def test_version_code_increases_across_reference_build_and_public_channel(self):
        state = {"referenceVersionCode": 640, "ready": {"versionCode": 645}}
        published = [
            {"tag_name": "v0.11.8"},
            {"tag_name": "personal-650"},
            {"tag_name": "personal-900", "draft": True},
            {"tag_name": "personal-999", "prerelease": True},
        ]
        with patch.object(release, "github_json", return_value=published):
            self.assertEqual(651, release.next_version_code(state, 643))
            self.assertEqual(652, release.next_version_code(state, 652))

    def test_daytime_missed_timer_does_not_start_a_build(self):
        early = dt.datetime(2026, 12, 7, 0, 29, tzinfo=dt.timezone(dt.timedelta(hours=8)))
        start = early + dt.timedelta(minutes=1)
        end = start + dt.timedelta(hours=5, minutes=30)
        self.assertIsNone(release.nightly_deadline(early, manual=False))
        self.assertEqual(end, release.nightly_deadline(start, manual=False))
        self.assertIsNone(release.nightly_deadline(end, manual=False))
        self.assertIsNone(release.nightly_deadline(start, manual=True))

    def test_only_real_passing_regression_results_allow_release(self):
        groups = {"regression": ("FilterTest",)}
        report_dir = self.state_dir / "app/build/test-results/testDebugUnitTest"
        report_dir.mkdir(parents=True)
        report = report_dir / f"TEST-{release.test_classes(groups)[0]}.xml"

        with self.assertRaises(release.ReleaseError):
            release.verify_test_reports(self.state_dir, "app", groups)
        for result in (
            '<testsuite tests="0"/>',
            '<testsuite tests="1" skipped="1"/>',
            '<testsuite tests="1" failures="1"/>',
            '<testsuite tests="1" errors="1"/>',
        ):
            with self.subTest(result=result):
                report.write_text(result)
                with self.assertRaises(release.ReleaseError):
                    release.verify_test_reports(self.state_dir, "app", groups)
        report.write_text('<testsuite tests="1"/>')
        release.verify_test_reports(self.state_dir, "app", groups)

    def test_scheduled_retry_waits_for_conflict_resolution(self):
        checkout = self.state_dir / "candidate/source"
        state = {"certificates": ["test-cert"], "pendingTag": "v0.11.8"}
        with patch.object(release, "git", return_value="custom-head\n"), \
             patch.object(release, "sdk_paths", return_value=(self.state_dir, self.state_dir)), \
             patch.object(release, "merge_candidate", side_effect=release.MergeConflict(checkout)) as merge:
            with self.assertRaises(release.MergeConflict):
                release.build_pending(self.state_dir, self.state_dir, state, None)
            release.build_pending(self.state_dir, self.state_dir, state, None)
            self.assertEqual(1, merge.call_count)
            self.assertEqual(str(checkout), release.read_state(self.state_dir)["mergeConflict"]["checkout"])

    def test_changed_metadata_stops_before_any_remote_write(self):
        tag = "personal-643"
        metadata = {"releaseTag": tag, "gitCommitSha": "abc", "artifacts": [{"name": "BiliPai.apk"}]}
        directory = self.state_dir / "ready" / tag
        directory.mkdir(parents=True)
        (directory / "build-metadata.json").write_text(json.dumps({**metadata, "gitCommitSha": "other"}))
        with patch.object(release, "require_github_write_access") as authorize:
            with self.assertRaisesRegex(release.ReleaseError, "metadata changed"):
                release.publish_ready(self.state_dir, self.state_dir, {"ready": metadata})
            authorize.assert_not_called()

    def test_release_lock_keeps_timers_from_building_twice(self):
        with release.release_lock(self.state_dir):
            with self.assertRaises(release.ReleaseError):
                with release.release_lock(self.state_dir):
                    self.fail("Duplicate timer obtained the release lock")


if __name__ == "__main__":
    unittest.main()
