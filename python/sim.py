"""Runs the Java simulator batch runner from Python."""

from __future__ import annotations

import os
import subprocess
from collections.abc import Mapping, Sequence
from pathlib import Path

PROJECT_ROOT = Path(__file__).resolve().parent.parent
CLASSES_DIR = PROJECT_ROOT / "target" / "classes"
CLASSPATH_FILE = PROJECT_ROOT / "target" / "cp.txt"


def _maven_command(*args: str) -> list[str]:
    if os.name == "nt":
        return ["cmd", "/c", str(PROJECT_ROOT / "mvnw.cmd"), *args]
    return [str(PROJECT_ROOT / "mvnw"), *args]


def _build_classpath() -> None:
    goals = [
        "-q",
        "compile",
        "dependency:build-classpath",
        "-Dmdep.outputFile=target/cp.txt",
    ]
    attempts = [_maven_command("-o", *goals), _maven_command(*goals)]
    failures = []
    for command in attempts:
        completed = subprocess.run(
            command, cwd=PROJECT_ROOT, capture_output=True, text=True
        )
        if completed.returncode == 0:
            return
        failures.append(completed.stderr.strip() or completed.stdout.strip())
    raise RuntimeError(
        "Could not compile the Java simulator.\n" + "\n".join(failures)
    )


def _classpath() -> str:
    if not CLASSES_DIR.is_dir() or not CLASSPATH_FILE.is_file():
        _build_classpath()
    if not CLASSES_DIR.is_dir() or not CLASSPATH_FILE.is_file():
        raise RuntimeError(
            "Java classes are missing; run './mvnw compile' in the project root"
        )
    stored = CLASSPATH_FILE.read_text(encoding="utf-8").strip()
    entries = [str(CLASSES_DIR)]
    entries.extend(part for part in stored.split(os.pathsep) if part)
    return os.pathsep.join(entries)


def run_experiments(
    *,
    architectures: Sequence[str],
    scenarios: Sequence[str],
    seeds: Sequence[int],
    duration: float | None = None,
    replicas: int | None = None,
    replicas_per_service: Mapping[str, int] | None = None,
    policy: str | None = None,
    sampling: float | None = None,
    output_root: Path | None = None,
) -> None:
    """Runs the Java batch runner for the selected experiments."""
    command = [
        "java",
        "-cp",
        _classpath(),
        "org.cloudsimplus.examples.RunExperiments",
        "--architectures",
        ",".join(architectures),
        "--scenarios",
        ",".join(scenarios),
        "--seeds",
        ",".join(str(seed) for seed in seeds),
    ]
    if duration is not None:
        command += ["--duration", str(duration)]
    if replicas is not None:
        command += ["--replicas", str(replicas)]
    if replicas_per_service is not None:
        spec = ",".join(
            f"{service}={count}"
            for service, count in replicas_per_service.items()
        )
        command += ["--replicas-per-service", spec]
    if policy is not None:
        command += ["--policy", policy]
    if sampling is not None:
        command += ["--sampling", str(sampling)]
    if output_root is not None:
        command += ["--output", str(output_root)]
    completed = subprocess.run(
        command, cwd=PROJECT_ROOT, capture_output=True, text=True
    )
    if completed.returncode != 0:
        detail = completed.stderr.strip() or completed.stdout.strip()
        raise RuntimeError(
            f"Simulator failed (exit {completed.returncode}):\n{detail}"
        )
