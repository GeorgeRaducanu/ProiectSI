"""Load the CSV metrics and JSON metadata produced by the Java simulator."""

from __future__ import annotations

import csv
import json
from collections.abc import Mapping
from dataclasses import dataclass
from pathlib import Path

PROJECT_ROOT = Path(__file__).resolve().parent.parent
DEFAULT_RESULTS_ROOT = PROJECT_ROOT / "results"

ARCHITECTURES = ("monolith", "microservices")
SCENARIOS = ("normal", "peak", "multifault", "degraded")
CRITICAL_SERVICES = ("catalog", "cart", "orders", "payment")
ALL_SERVICES = (*CRITICAL_SERVICES, "notification")
MONOLITH_SERVICE = "monolith"


@dataclass(frozen=True)
class Sample:
    time: float
    service: str
    vms_up: int
    cpu_util: float


@dataclass(frozen=True)
class Request:
    request_id: int
    architecture: str
    arrival_time: float
    finish_time: float
    success: bool

    @property
    def latency(self) -> float:
        return self.finish_time - self.arrival_time


@dataclass(frozen=True)
class Fault:
    time: float
    entity_id: str
    service: str
    event: str


@dataclass(frozen=True)
class ServiceFaultParams:
    mttf: float
    mttr: float


@dataclass(frozen=True)
class RunMetadata:
    architecture: str
    scenario: str
    seed: int
    duration: float
    sampling_interval: float
    replicas_per_service: Mapping[str, int]
    allocation_policies: Mapping[str, str]
    faults: Mapping[str, ServiceFaultParams]
    degradation: Mapping[str, float]
    hop_overhead: Mapping[str, float]
    shop: Mapping[str, int]

    @property
    def critical_services(self) -> tuple[str, ...]:
        if self.architecture == "monolith":
            return (MONOLITH_SERVICE,)
        return CRITICAL_SERVICES

    @classmethod
    def from_dict(cls, data: Mapping[str, object]) -> RunMetadata:
        raw_faults = data["faults"]
        assert isinstance(raw_faults, Mapping)
        faults = {
            str(service): ServiceFaultParams(
                mttf=float(params["mttf"]),  # type: ignore[index]
                mttr=float(params["mttr"]),  # type: ignore[index]
            )
            for service, params in raw_faults.items()
        }
        return cls(
            architecture=str(data["architecture"]),
            scenario=str(data["scenario"]),
            seed=int(data["seed"]),  # type: ignore[arg-type]
            duration=float(data["duration"]),  # type: ignore[arg-type]
            sampling_interval=float(data["samplingInterval"]),  # type: ignore[arg-type]
            replicas_per_service={
                str(service): int(count)
                for service, count in data["replicasPerService"].items()  # type: ignore[union-attr]
            },
            allocation_policies=dict(data["allocationPolicies"]),  # type: ignore[arg-type]
            faults=faults,
            degradation=dict(data["degradation"]),  # type: ignore[arg-type]
            hop_overhead=dict(data["hopOverhead"]),  # type: ignore[arg-type]
            shop={
                str(service): int(size)
                for service, size in data["shop"].items()  # type: ignore[union-attr]
            },
        )


@dataclass(frozen=True)
class RunData:
    directory: Path
    metadata: RunMetadata
    requests: tuple[Request, ...]
    samples: tuple[Sample, ...]
    faults: tuple[Fault, ...]

    @property
    def architecture(self) -> str:
        return self.metadata.architecture

    @property
    def scenario(self) -> str:
        return self.metadata.scenario

    @property
    def seed(self) -> int:
        return self.metadata.seed

    @property
    def duration(self) -> float:
        return self.metadata.duration


def _parse_bool(value: str, field: str) -> bool:
    normalized = value.strip().lower()
    if normalized == "true":
        return True
    if normalized == "false":
        return False
    raise ValueError(f"Invalid {field} value: {value!r}")


def _load_requests(path: Path) -> tuple[Request, ...]:
    with path.open(encoding="utf-8", newline="") as handle:
        reader = csv.DictReader(handle)
        return tuple(
            Request(
                request_id=int(row["requestId"]),
                architecture=row["arch"],
                arrival_time=float(row["arrivalTime"]),
                finish_time=float(row["finishTime"]),
                success=_parse_bool(row["success"], "success"),
            )
            for row in reader
            if row
        )


def _load_samples(path: Path) -> tuple[Sample, ...]:
    with path.open(encoding="utf-8", newline="") as handle:
        reader = csv.DictReader(handle)
        return tuple(
            Sample(
                time=float(row["time"]),
                service=row["service"],
                vms_up=int(row["vmsUp"]),
                cpu_util=float(row["cpuUtil"]),
            )
            for row in reader
            if row
        )


def _load_faults(path: Path) -> tuple[Fault, ...]:
    with path.open(encoding="utf-8", newline="") as handle:
        reader = csv.DictReader(handle)
        faults = []
        for row in reader:
            if not row:
                continue
            event = row["event"].strip()
            if event not in {"DOWN", "UP"}:
                raise ValueError(f"Invalid fault event: {event!r}")
            faults.append(
                Fault(
                    time=float(row["time"]),
                    entity_id=row["entityId"],
                    service=row["service"],
                    event=event,
                )
            )
        return tuple(faults)


def load_run(run_dir: Path) -> RunData:
    """Loads one run directory (CSV metrics and metadata)."""
    run_dir = Path(run_dir)
    required = (
        "metadata.json",
        "requests.csv",
        "samples.csv",
        "faults.csv",
    )
    missing = [name for name in required if not (run_dir / name).is_file()]
    if missing:
        raise FileNotFoundError(
            f"Run directory {run_dir} is missing: {', '.join(missing)}"
        )
    metadata_raw = json.loads(
        (run_dir / "metadata.json").read_text(encoding="utf-8")
    )
    return RunData(
        directory=run_dir,
        metadata=RunMetadata.from_dict(metadata_raw),
        requests=_load_requests(run_dir / "requests.csv"),
        samples=_load_samples(run_dir / "samples.csv"),
        faults=_load_faults(run_dir / "faults.csv"),
    )


def _validate_metadata_location(
    run: RunData,
    architecture: str,
    scenario: str,
    seed: int,
    directory: Path,
) -> None:
    metadata = run.metadata
    if (
        metadata.architecture != architecture
        or metadata.scenario != scenario
        or metadata.seed != seed
    ):
        raise ValueError(
            f"Metadata in {directory} does not match its location "
            f"({architecture}/{scenario}/seed_{seed}): found "
            f"{metadata.architecture}/{metadata.scenario}/"
            f"seed_{metadata.seed}"
        )


def load_runs(
    results_root: Path = DEFAULT_RESULTS_ROOT,
    *,
    architecture: str | None = None,
    scenario: str | None = None,
    seed: int | None = None,
) -> list[RunData]:
    """Loads every matching run under ``<results_root>/<arch>/<scenario>/seed_<k>``.

    Runs are returned ordered by architecture, scenario and numeric seed.
    Directories without a ``metadata.json`` file are ignored.
    """
    root = Path(results_root)
    if not root.is_dir():
        raise FileNotFoundError(f"Results directory not found: {root}")
    architectures = (
        (architecture,) if architecture is not None else ARCHITECTURES
    )
    runs: list[RunData] = []
    for arch in architectures:
        arch_dir = root / arch
        if not arch_dir.is_dir():
            continue
        scenarios = (scenario,) if scenario is not None else SCENARIOS
        for name in scenarios:
            scenario_dir = arch_dir / name
            if not scenario_dir.is_dir():
                continue
            candidates = []
            for seed_dir in scenario_dir.glob("seed_*"):
                if not (seed_dir / "metadata.json").is_file():
                    continue
                try:
                    seed_number = int(seed_dir.name.removeprefix("seed_"))
                except ValueError:
                    continue
                if seed is not None and seed_number != seed:
                    continue
                candidates.append((seed_number, seed_dir))
            for seed_number, seed_dir in sorted(candidates):
                run = load_run(seed_dir)
                _validate_metadata_location(
                    run, arch, name, seed_number, seed_dir
                )
                runs.append(run)
    if not runs:
        raise FileNotFoundError(
            f"No runs found under {root} "
            f"(architecture={architecture}, scenario={scenario}, seed={seed})"
        )
    return runs
