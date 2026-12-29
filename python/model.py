"""Theoretical availability formulas and their comparison with measurements.

Formulas from the project brief:

* A_vm = MTTF / (MTTF + MTTR)
* monolith with n replicas: A_mono = 1 - (1 - A_vm)^n
* microservices over the critical services:
  A_micro = product_i [1 - (1 - A_i)^n_i]
"""

from __future__ import annotations

import argparse
import math
from collections.abc import Mapping, Sequence
from pathlib import Path

from estimate import ScenarioSummary, summarize_runs
from results_io import (
    CRITICAL_SERVICES,
    DEFAULT_RESULTS_ROOT,
    MONOLITH_SERVICE,
    RunData,
    RunMetadata,
    load_runs,
)


def _require_probability(value: float, field: str) -> None:
    if not math.isfinite(value) or not 0.0 <= value <= 1.0:
        raise ValueError(f"{field} must be in [0, 1], got {value}")


def vm_availability(mttf: float, mttr: float) -> float:
    """Availability of a single VM: MTTF / (MTTF + MTTR)."""
    for name, value in (("mttf", mttf), ("mttr", mttr)):
        if not math.isfinite(value) or value <= 0:
            raise ValueError(f"{name} must be positive and finite")
    return mttf / (mttf + mttr)


def replicated_availability(
    single_replica_availability: float,
    replicas: int,
) -> float:
    """Availability of a group of independent replicas: 1 - (1 - A)^n."""
    _require_probability(
        single_replica_availability, "single_replica_availability"
    )
    if isinstance(replicas, bool) or not isinstance(replicas, int) or replicas < 1:
        raise ValueError("replicas must be a positive integer")
    return 1.0 - (1.0 - single_replica_availability) ** replicas


def monolith_availability(
    single_replica_availability: float,
    replicas: int,
) -> float:
    """Monolith availability with ``replicas`` independent VMs."""
    return replicated_availability(single_replica_availability, replicas)


def microservices_availability(
    service_availability: Mapping[str, float],
    replicas: Mapping[str, int],
    critical_services: Sequence[str] = CRITICAL_SERVICES,
) -> float:
    """Availability of the serial critical microservice chain."""
    if not critical_services:
        raise ValueError("critical_services must not be empty")
    product = 1.0
    for service in critical_services:
        if service not in service_availability:
            raise KeyError(f"Missing availability for service {service!r}")
        if service not in replicas:
            raise KeyError(f"Missing replicas for service {service!r}")
        product *= replicated_availability(
            service_availability[service], replicas[service]
        )
    return product


def theoretical_from_metadata(metadata: RunMetadata) -> float:
    """Computes the theoretical availability from the configured parameters."""
    if metadata.architecture == "monolith":
        params = metadata.faults[MONOLITH_SERVICE]
        availability = vm_availability(params.mttf, params.mttr)
        return monolith_availability(
            availability,
            metadata.replicas_per_service[MONOLITH_SERVICE],
        )
    if metadata.architecture == "microservices":
        per_service = {}
        for service in CRITICAL_SERVICES:
            params = metadata.faults[service]
            per_service[service] = vm_availability(params.mttf, params.mttr)
        return microservices_availability(
            per_service, metadata.replicas_per_service
        )
    raise ValueError(f"Unsupported architecture: {metadata.architecture!r}")


def theoretical_from_estimates(
    summary: ScenarioSummary,
) -> float | None:
    """Computes the theoretical availability using MTTF/MTTR estimated from
    the observed fault log, or None when the estimates are unavailable."""
    replicas = summary.replicas_per_service
    if summary.architecture == "monolith":
        estimate = summary.fault_estimates.get(MONOLITH_SERVICE)
        if (
            estimate is None
            or estimate.mttf is None
            or estimate.mttr is None
        ):
            return None
        availability = vm_availability(estimate.mttf, estimate.mttr)
        return monolith_availability(availability, replicas[MONOLITH_SERVICE])
    if summary.architecture == "microservices":
        per_service = {}
        for service in CRITICAL_SERVICES:
            estimate = summary.fault_estimates.get(service)
            if (
                estimate is None
                or estimate.mttf is None
                or estimate.mttr is None
            ):
                return None
            per_service[service] = vm_availability(
                estimate.mttf, estimate.mttr
            )
        return microservices_availability(per_service, replicas)
    raise ValueError(f"Unsupported architecture: {summary.architecture!r}")


def _format_probability(value: float | None) -> str:
    return "n/a" if value is None else f"{value * 100:6.2f}%"


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument(
        "--results",
        type=Path,
        default=DEFAULT_RESULTS_ROOT,
        help="results root directory",
    )
    args = parser.parse_args(argv)

    runs: list[RunData] = load_runs(args.results)
    metadata_by_group: dict[tuple[str, str], RunMetadata] = {}
    for run in runs:
        metadata_by_group.setdefault(
            (run.architecture, run.scenario), run.metadata
        )

    print(
        f"{'scenario':<10} {'architecture':<13} {'theory':>8} "
        f"{'theory~est':>10} {'measured req':>12} {'measured time':>13}"
    )
    for summary in summarize_runs(runs):
        metadata = metadata_by_group[
            (summary.architecture, summary.scenario)
        ]
        theory = theoretical_from_metadata(metadata)
        estimated = theoretical_from_estimates(summary)
        print(
            f"{summary.scenario:<10} {summary.architecture:<13} "
            f"{_format_probability(theory):>8} "
            f"{_format_probability(estimated):>10} "
            f"{_format_probability(summary.request_availability):>12} "
            f"{_format_probability(summary.time_availability):>13}"
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
