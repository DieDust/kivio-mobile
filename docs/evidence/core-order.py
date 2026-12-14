"""Run automation history and lifecycle regressions with local Cargo dependencies only."""
import os
import subprocess
import sys
import tempfile
from pathlib import Path

mobile = Path(__file__).resolve().parents[2]
desktop = Path(sys.argv[1]).resolve()
revision = "cb228810a94007cf0d0c75da47eadf1edd55ec55"
module = "src-tauri/src/automation"


def section(source, start, stop):
    first = source.index(start)
    return source[first:source.index(stop, first)]


with tempfile.TemporaryDirectory(prefix="kivio-order-") as workspace:
    project = Path(workspace)
    source = project / module
    source.mkdir(parents=True)
    for name in ["state", "history", "storage", "runner", "types", "application", "commands"]:
        data = subprocess.check_output(["git", "-C", desktop, "show", f"{revision}:{module}/{name}.rs"])
        (source / f"{name}.rs").write_bytes(data)
    original = (source / "history.rs").read_text()
    for patch in ["automation-cancel", "automation-order"]:
        subprocess.run(["git", "apply", "--include", f"{module}/*", mobile / f"host/{patch}.patch"],
                       cwd=project, check=True)
    (project / "Cargo.toml").write_text("""
[package]
name = "kivio-order-check"
version = "0.0.0"
edition = "2021"
[dependencies]
chrono = "=0.4.43"
serde = { version = "=1.0.228", features = ["derive"] }
serde_json = "=1.0.157"
[dev-dependencies]
tempfile = "=3.24.0"
uuid = { version = "=1.20.0", features = ["v4"] }
""")
    src = project / "src"
    src.mkdir()
    # Extract the tested functions unchanged. External Bot transport is not used here.
    (src / "lib.rs").write_text("""
#![allow(dead_code)]
mod bots { pub mod peer { pub type PeerRequestStatus = serde_json::Value; } }
mod state;
mod types;
mod history;
""")
    (src / "state.rs").write_bytes((source / "state.rs").read_bytes())
    (src / "types.rs").write_text((source / "types.rs").read_text().split("#[cfg(test)]")[0])
    storage = (source / "storage.rs").read_text()
    patched = (source / "history.rs").read_text()
    tests = patched[patched.index("    #[test]\n    fn rapid_restart"):]
    env = dict(os.environ, CARGO_TARGET_DIR=str(project / "target"), CARGO_BUILD_JOBS="2")
    for title, code in [("Before automation-order.patch", original), ("After automation-order.patch", patched)]:
        print(title, flush=True)
        excerpt = (
            "use std::{fs, path::{Path, PathBuf}};\n"
            "use super::types::{AutomationRun, AutomationRunSummary};\n"
            + section(storage, "pub(crate) fn validate_id", "fn now_iso")
            + section(code, "const MAX_RUNS_PER_AUTOMATION", "pub(crate) fn delete_all")
            + section(code, "pub(super) fn write_run_in", "pub(crate) fn list(")
            + section(code, "fn list_in(", "pub(crate) fn get(")
            + section(code, "pub(super) fn read_run_file", "#[cfg(test)]")
            + "#[cfg(test)] mod tests { use super::*;\n" + tests
        )
        (src / "history.rs").write_text(excerpt)
        cmd = ["cargo", "test", "--lib", "--offline", "--quiet", "--", "--test-threads=1", "--format=pretty"]
        result = subprocess.run(cmd, cwd=project, env=env, capture_output=True, text=True)
        print(result.stdout.strip(), flush=True)
        if code == original:
            assert result.returncode and "5 passed; 1 failed" in result.stdout, result.stderr
            assert "rapid_restart_is_visible_with_legacy_and_tied_timestamps ... FAILED" in result.stdout
        else:
            assert result.returncode == 0 and "6 passed; 0 failed" in result.stdout, result.stderr
