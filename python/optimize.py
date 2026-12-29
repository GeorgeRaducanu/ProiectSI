"""Minimal replica counts to reach a theoretical availability target.

For a target availability (default 99.9%) this module computes the cheapest
replica configuration using the analytical formulas from ``model.py``,
compares it with the baseline configuration and, with ``--verify``, runs the
simulator with the optimized replicas to compare the measured availability
before and after.

Cost is the number of critical VMs: replicas of the monolith's replica group
for ``monolith``, or the sum of the critical microservice replicas for
``microservices``. Notification replicas are non-critical and excluded from
both availability and cost.
"""

from __future__ import annotations

import argparse
import itertools
import math
import shutil
from collections.abc import Mapping, Sequence
from dataclasses import dataclass
from pathlib import Path

import sim
from estimate import FaultEstimate, ScenarioSummary, summarize_group
from model import (
    microservices_availability,
    monolith_availability,
    replicated_availability,
    vm_availability,
)
from results_io import (
    CRITICAL_SERVICES,
    DEFAULT_RESULTS_ROOT,
    MONOLITH_SERVICE,
    RunData,
    RunMetadata,
    load_runs,
)

DEFAULT_TARGET = 0.999
DEFAULT_MAX_REPLICAS = 10
DEFAULT_VERIFY_ROOT = Path("target/optimization-verify")


@dataclass(frozen=True)
class OptimizationResult:
    replicas: Mapping[str, int]
    availability: float
    cost: float


def _validate_target(target: float) -> None:
    if not math.isfinite(target) or not 0.0 < target <= 1.0:
        raise ValueError("target must be in (0, 1]")


def _validate_max_replicas(max_replicas: int) -> None:
    if max_replicas < 1:
        raise ValueError("max_replicas must be positive")


def minimal_monolith_replicas(
    single_replica_availability: float,
    target: float,
    *,
    max_replicas: int = DEFAULT_MAX_REPLICAS,
    cost_per_replica: float = 1.0,
) -> OptimizationResult:
    """Finds the smallest monolith replica count reaching ``target``."""
    _validate_target(target)
    _validate_max_replicas(max_replicas)
    if not math.isfinite(cost_per_replica) or cost_per_replica <= 0:
        raise ValueError("cost_per_replica must be positive and finite")
    for replicas in range(1, max_replicas + 1):
        availability = replicated_availability(
            single_replica_availability, replicas
        )
        if availability >= target:
            return OptimizationResult(
                replicas={MONOLITH_SERVICE: replicas},
                availability=availability,
                cost=replicas * cost_per_replica,
            )
    raise ValueError(
        f"Target availability {target} is not reachable with at most "
        f"{max_replicas} replicas"
    )


def _is_better(
    candidate: OptimizationResult, best: OptimizationResult
) -> bool:
    tolerance = 1e-12
    if candidate.cost < best.cost - tolerance:
        return True
    if math.isclose(
        candidate.cost, best.cost, rel_tol=0.0, abs_tol=tolerance
    ):
        return candidate.availability > best.availability + tolerance
    return False


def minimal_microservices_replicas(
    service_availability: Mapping[str, float],
    target: float,
    *,
    max_replicas: int = DEFAULT_MAX_REPLICAS,
    weights: Mapping[str, float] | None = None,
) -> OptimizationResult:
    """Finds the cheapest per-service replica counts reaching ``target``.

    The search is exhaustive over ``1..max_replicas`` per critical service,
    which is small for the four shop services, and therefore guarantees the
    minimum cost. ``weights`` optionally assigns a cost per replica to each
    service (default 1.0).
    """
    _validate_target(target)
    _validate_max_replicas(max_replicas)
    services = CRITICAL_SERVICES
    for service in services:
        if service not in service_availability:
            raise KeyError(f"Missing availability for service {service!r}")
    costs = {
        service: (weights or {}).get(service, 1.0)
        for service in services
    }
    for service, weight in costs.items():
        if not math.isfinite(weight) or weight <= 0:
            raise ValueError(
                f"weight for {service} must be positive and finite"
            )

    best: OptimizationResult | None = None
    ranges = range(1, max_replicas + 1)
    for counts in itertools.product(ranges, repeat=len(services)):
        availability = 1.0
        cost = 0.0
        for service, count in zip(services, counts):
            availability *= replicated_availability(
                service_availability[service], count
            )
            cost += costs[service] * count
        if availability < target:
            continue
        candidate = OptimizationResult(
            replicas=dict(zip(services, counts)),
            availability=availability,
            cost=cost,
        )
        if best is None or _is_better(candidate, best):
            best = candidate
    if best is None:
        raise ValueError(
            f"Target availability {target} is not reachable with at most "
            f"{max_replicas} replicas per service"
        )
    return best


def _single_availability(
    service: str,
    metadata: RunMetadata,
    fault_estimates: Mapping[str, FaultEstimate] | None,
) -> float:
    """Per-VM availability from estimated faults when given, configured otherwise."""
    if fault_estimates is not None:
        estimate = fault_estimates.get(service)
        if (
            estimate is not None
            and estimate.mttf is not None
            and estimate.mttr is not None
        ):
            return vm_availability(estimate.mttf, estimate.mttr)
    params = metadata.faults[service]
    return vm_availability(params.mttf, params.mttr)


def theoretical_availability(
    metadata: RunMetadata,
    replicas: Mapping[str, int],
    fault_estimates: Mapping[str, FaultEstimate] | None = None,
) -> float:
    """Theoretical availability for ``replicas``.

    With ``fault_estimates`` it uses the MLE MTTF/MTTR from the fault log
    (falling back to the configured values for missing services); without it,
    it uses the configured values only.
    """
    if metadata.architecture == "monolith":
        return monolith_availability(
            _single_availability(MONOLITH_SERVICE, metadata, fault_estimates),
            replicas[MONOLITH_SERVICE],
        )
    if metadata.architecture == "microservices":
        per_service = {
            service: _single_availability(
                service, metadata, fault_estimates
            )
            for service in CRITICAL_SERVICES
        }
        return microservices_availability(per_service, replicas)
    raise ValueError(
        f"Unsupported architecture: {metadata.architecture!r}"
    )


def optimize_architecture(
    metadata: RunMetadata,
    *,
    target: float = DEFAULT_TARGET,
    max_replicas: int = DEFAULT_MAX_REPLICAS,
    fault_estimates: Mapping[str, FaultEstimate] | None = None,
) -> OptimizationResult:
    """Computes the optimal replicas for the architecture in ``metadata``.

    When ``fault_estimates`` is provided (as the CLI does with the MLE
    estimates from the baseline fault logs), the per-service availability is
    derived from those estimates, so weaker services receive more replicas;
    otherwise the nominal configured MTTF/MTTR are used.
    """
    if metadata.architecture == "monolith":
        availability = _single_availability(
            MONOLITH_SERVICE, metadata, fault_estimates
        )
        return minimal_monolith_replicas(
            availability,
            target,
            max_replicas=max_replicas,
        )
    if metadata.architecture == "microservices":
        service_availability = {
            service: _single_availability(
                service, metadata, fault_estimates
            )
            for service in CRITICAL_SERVICES
        }
        return minimal_microservices_replicas(
            service_availability,
            target,
            max_replicas=max_replicas,
        )
    raise ValueError(
        f"Unsupported architecture: {metadata.architecture!r}"
    )


def baseline_cost(metadata: RunMetadata) -> float:
    """Critical VM count of the baseline configuration."""
    if metadata.architecture == "monolith":
        return float(metadata.replicas_per_service[MONOLITH_SERVICE])
    return float(
        sum(
            metadata.replicas_per_service[service]
            for service in CRITICAL_SERVICES
        )
    )


def _format_replicas(
    architecture: str, replicas: Mapping[str, int]
) -> str:
    if architecture == "monolith":
        return f"monolith={replicas[MONOLITH_SERVICE]}"
    return ", ".join(
        f"{service}={replicas[service]}" for service in CRITICAL_SERVICES
    )


def _format_availability(value: float | None) -> str:
    return "n/a" if value is None else f"{value * 100:.2f}%"


def _common_policy(metadata: RunMetadata) -> str:
    policies = set(metadata.allocation_policies.values())
    if len(policies) != 1:
        raise ValueError(
            "verification requires a single allocation policy across services"
        )
    return next(iter(policies))


def _verify_architecture(
    architecture: str,
    scenario: str,
    baseline_runs: Sequence[RunData],
    result: OptimizationResult,
    verify_output: Path,
) -> ScenarioSummary:
    metadata = baseline_runs[0].metadata
    seeds = sorted({run.seed for run in baseline_runs})
    target_directory = verify_output / architecture / scenario
    if target_directory.exists():
        shutil.rmtree(target_directory)
    if architecture == "monolith":
        sim.run_experiments(
            architectures=[architecture],
            scenarios=[scenario],
            seeds=seeds,
            duration=metadata.duration,
            replicas=result.replicas[MONOLITH_SERVICE],
            policy=_common_policy(metadata),
            sampling=metadata.sampling_interval,
            output_root=verify_output,
        )
    else:
        replicas_per_service = dict(result.replicas)
        replicas_per_service["notification"] = metadata.replicas_per_service[
            "notification"
        ]
        sim.run_experiments(
            architectures=[architecture],
            scenarios=[scenario],
            seeds=seeds,
            duration=metadata.duration,
            replicas_per_service=replicas_per_service,
            policy=_common_policy(metadata),
            sampling=metadata.sampling_interval,
            output_root=verify_output,
        )
    verified_runs = load_runs(
        verify_output, architecture=architecture, scenario=scenario
    )
    return summarize_group(architecture, scenario, verified_runs)


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument(
        "--results",
        type=Path,
        default=DEFAULT_RESULTS_ROOT,
        help="baseline results root directory",
    )
    parser.add_argument(
        "--scenario", default="normal", help="scenario to optimize"
    )
    parser.add_argument(
        "--target",
        type=float,
        default=DEFAULT_TARGET,
        help="target availability, e.g. 0.999 for 99.9%%",
    )
    parser.add_argument(
        "--max-replicas",
        type=int,
        default=DEFAULT_MAX_REPLICAS,
        help="maximum replicas per service to search",
    )
    parser.add_argument(
        "--architectures",
        default="monolith,microservices",
        help="comma-separated architectures to optimize",
    )
    parser.add_argument(
        "--verify",
        action="store_true",
        help="run the simulator with the optimized replicas and compare "
        "measured availability before/after",
    )
    parser.add_argument(
        "--verify-output",
        type=Path,
        default=DEFAULT_VERIFY_ROOT,
        help="output root for verification simulations",
    )
    args = parser.parse_args(argv)

    architectures = [
        item.strip()
        for item in args.architectures.split(",")
        if item.strip()
    ]
    if not architectures:
        raise SystemExit("At least one architecture is required")

    verify_output: Path | None = None
    if args.verify:
        verify_output = args.verify_output
        if not verify_output.is_absolute():
            verify_output = sim.PROJECT_ROOT / verify_output
        verify_output = verify_output.resolve()
        results_root = args.results.resolve()
        if (
            verify_output == results_root
            or verify_output.is_relative_to(results_root)
            or results_root.is_relative_to(verify_output)
        ):
            raise SystemExit(
                "--verify-output must be outside the baseline results "
                f"directory ({results_root})"
            )

    baseline_runs = load_runs(args.results, scenario=args.scenario)
    runs_by_architecture: dict[str, list[RunData]] = {}
    for run in baseline_runs:
        runs_by_architecture.setdefault(run.architecture, []).append(run)
    missing = [
        architecture
        for architecture in architectures
        if architecture not in runs_by_architecture
    ]
    if missing:
        raise SystemExit(
            f"No baseline results for scenario {args.scenario!r} and "
            f"architecture(s) {', '.join(missing)} under {args.results}"
        )

    print(
        f"Scenario: {args.scenario}; "
        f"target availability >= {args.target * 100:.2f}%"
    )
    results: dict[str, OptimizationResult] = {}
    summaries: dict[str, ScenarioSummary] = {}
    for architecture in architectures:
        architecture_runs = runs_by_architecture[architecture]
        metadata = architecture_runs[0].metadata
        summary = summarize_group(
            architecture, args.scenario, architecture_runs
        )
        summaries[architecture] = summary
        estimates = summary.fault_estimates
        result = optimize_architecture(
            metadata,
            target=args.target,
            max_replicas=args.max_replicas,
            fault_estimates=estimates,
        )
        results[architecture] = result
        baseline_nominal = theoretical_availability(
            metadata, metadata.replicas_per_service
        )
        baseline_estimated = theoretical_availability(
            metadata, metadata.replicas_per_service, estimates
        )
        optimized_nominal = theoretical_availability(
            metadata, result.replicas
        )
        optimized_estimated = theoretical_availability(
            metadata, result.replicas, estimates
        )
        print(f"  {architecture}:")
        print(
            f"    baseline : {_format_replicas(architecture, metadata.replicas_per_service)}, "
            f"critical VMs {baseline_cost(metadata):.0f}, "
            f"theory nominal {baseline_nominal * 100:.3f}%, "
            f"from estimates {baseline_estimated * 100:.3f}%"
        )
        print(
            f"    optimized: {_format_replicas(architecture, result.replicas)}, "
            f"critical VMs {result.cost:.0f}, "
            f"theory nominal {optimized_nominal * 100:.3f}%, "
            f"from estimates {optimized_estimated * 100:.3f}%"
        )

    if args.verify:
        assert verify_output is not None
        print("Verification (simulated with optimized replicas):")
        for architecture in architectures:
            before = summaries[architecture]
            after = _verify_architecture(
                architecture,
                args.scenario,
                runs_by_architecture[architecture],
                results[architecture],
                verify_output,
            )
            print(f"  {architecture} (seeds {list(before.seeds)}):")
            print(
                f"    before: request availability "
                f"{_format_availability(before.request_availability)}, "
                f"time availability "
                f"{_format_availability(before.time_availability)}"
            )
            print(
                f"    after : request availability "
                f"{_format_availability(after.request_availability)}, "
                f"time availability "
                f"{_format_availability(after.time_availability)}"
            )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
