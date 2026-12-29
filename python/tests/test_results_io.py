"""Tests for loading run directories."""

from __future__ import annotations

import json
from pathlib import Path

import pytest

from results_io import load_run, load_runs

METADATA = {
    "architecture": "monolith",
    "scenario": "normal",
    "seed": 3,
    "duration": 10.0,
    "samplingInterval": 1.0,
    "replicasPerService": {"monolith": 2},
    "allocationPolicies": {"monolith": "round-robin"},
    "faults": {"monolith": {"mttf": 60.0, "mttr": 5.0}},
    "degradation": {"degradedReplicas": 0, "mipsFactor": 1.0},
    "hopOverhead": {"lengthFactor": 0.05, "delaySeconds": 0.0},
    "shop": {"catalog": 200, "cart": 100, "orders": 300, "payment": 400,
             "notification": 100},
}


def _write_run(directory: Path, seed: int, metadata: dict | None) -> None:
    directory.mkdir(parents=True, exist_ok=True)
    if metadata is not None:
        (directory / "metadata.json").write_text(
            json.dumps({**metadata, "seed": seed}), encoding="utf-8"
        )
    (directory / "requests.csv").write_text(
        "requestId,arch,arrivalTime,finishTime,success\n"
        "0,monolith,1.0,2.5,true\n"
        "1,monolith,3.0,3.0,false\n",
        encoding="utf-8",
    )
    (directory / "samples.csv").write_text(
        "time,service,vmsUp,cpuUtil\n1.0,monolith,2,0.25\n",
        encoding="utf-8",
    )
    (directory / "faults.csv").write_text(
        "time,entityId,service,event\n4.0,0,monolith,DOWN\n",
        encoding="utf-8",
    )


def test_load_run_parses_csv_and_metadata(tmp_path: Path) -> None:
    _write_run(tmp_path / "seed_3", 3, METADATA)

    run = load_run(tmp_path / "seed_3")

    assert run.architecture == "monolith"
    assert run.scenario == "normal"
    assert run.seed == 3
    assert run.duration == 10.0
    assert run.metadata.replicas_per_service == {"monolith": 2}
    assert run.metadata.faults["monolith"].mttf == 60.0
    assert [request.success for request in run.requests] == [True, False]
    assert run.requests[0].latency == pytest.approx(1.5)
    assert run.samples[0].vms_up == 2
    assert run.faults[0].event == "DOWN"


def test_load_runs_filters_sorts_and_ignores_incomplete_dirs(
    tmp_path: Path,
) -> None:
    _write_run(tmp_path / "monolith" / "normal" / "seed_10", 10, METADATA)
    _write_run(tmp_path / "monolith" / "normal" / "seed_2", 2, METADATA)
    _write_run(
        tmp_path / "monolith" / "normal" / "seed_99", 99, None
    )
    micro_metadata = {
        **METADATA,
        "architecture": "microservices",
        "scenario": "peak",
    }
    _write_run(
        tmp_path / "microservices" / "peak" / "seed_1", 1, micro_metadata
    )

    runs = load_runs(tmp_path, architecture="monolith", scenario="normal")
    assert [run.seed for run in runs] == [2, 10]

    peak_micro = load_runs(
        tmp_path, architecture="microservices", scenario="peak"
    )
    assert [run.seed for run in peak_micro] == [1]

    with pytest.raises(FileNotFoundError):
        load_runs(tmp_path, architecture="monolith", scenario="degraded")
    with pytest.raises(FileNotFoundError):
        load_runs(tmp_path / "missing")


def test_load_runs_rejects_metadata_that_disagrees_with_location(
    tmp_path: Path,
) -> None:
    wrong = {**METADATA, "scenario": "peak"}
    _write_run(tmp_path / "monolith" / "normal" / "seed_1", 1, wrong)

    with pytest.raises(ValueError, match="does not match"):
        load_runs(tmp_path, architecture="monolith", scenario="normal")
