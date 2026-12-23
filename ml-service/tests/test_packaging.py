"""The same model must come out of the same code: exact package versions, and training that never edits a tracked file."""
import re
import shutil
import subprocess
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parent.parent


@pytest.mark.parametrize("name", ["requirements.txt", "requirements-dev.txt"])
def test_every_package_is_pinned_exactly(name):
    lines = [line.split("#")[0].strip() for line in (ROOT / name).read_text().splitlines()]
    packages = [line for line in lines if line and not line.startswith("-r ")]
    assert packages
    assert [p for p in packages if not re.fullmatch(r"[A-Za-z0-9_.-]+==[0-9][A-Za-z0-9.]*(; .+)?", p)] == []


@pytest.mark.skipif(shutil.which("git") is None, reason="needs git")
def test_what_training_writes_is_ignored_by_git():
    tracked = subprocess.run(["git", "ls-files", "models"], cwd=ROOT, capture_output=True, text=True, check=True).stdout.split()
    assert tracked == []
    for name in ("models/metrics.json", "models/fraud_model.joblib"):
        assert subprocess.run(["git", "check-ignore", "-q", name], cwd=ROOT).returncode == 0, name


def test_the_recorded_results_name_their_dataset():
    import json
    recorded = json.loads((ROOT / "results" / "metrics.json").read_text())
    assert recorded["dataset"]["source"] in ("synthetic", "paysim")
    assert recorded["results"]
