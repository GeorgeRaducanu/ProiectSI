"""Empirical estimates from the simulator CSV metrics.

Computes, for every architecture/scenario group of runs:

* MTTF and MTTR per service from ``faults.csv`` as right-censored exponential
  maximum-likelihood estimates: total UP exposure divided by the number of
  DOWN transitions (MTTF), and total DOWN exposure divided by the number of UP
  transitions (MTTR). This equals the mean interval duration when every
  interval is observed, and avoids the downward bias of simply averaging
  completed intervals at the end of a finite run;
* the arrival rate from the number of requests over the simulated time;
* measured availability per request (successful / total) and per time (the
  fraction of time with at least one replica up for every critical service);
* latency mean and p95 over successful requests.
"""

from __future__ import annotations

import argparse
import math
import statistics
from collections import defaultdict
from collections.abc import Mapping, Sequence
from dataclasses import dataclass
from pathlib import Path

from results_io import (
    ARCHITECTURES,
    CRITICAL_SERVICES,
    DEFAULT_RESULTS_ROOT,
    MONOLITH_SERVICE,
    SCENARIOS,
    Fault,
    Request,
    RunData,
    RunMetadata,
    load_runs,
)

SERVICE_ORDER = (
    "catalog",
    "cart",
    "orders",
    "payment",
    "notification",
    MONOLITH_SERVICE,
)


def _service_sort_key(service: str) -> tuple[int, str]:
    try:
        return SERVICE_ORDER.index(service), service
    except ValueError:
        return len(SERVICE_ORDER), service


@dataclass(frozen=True)
class ServiceExposure:
    up_time: float
    down_time: float
    failures: int
    repairs: int


@dataclass(frozen=True)
class FaultEstimate:
    service: str
    mttf: float | None
    mttr: float | None
    failures: int
    repairs: int

    @property
    def availability(self) -> float | None:
        if self.mttf is None or self.mttr is None:
            return None
        total = self.mttf + self.mttr
        return self.mttf / total if total > 0 else None


@dataclass(frozen=True)
class TimeAvailability:
    chain: float
    per_service: Mapping[str, float]


@dataclass(frozen=True)
class ScenarioSummary:
    architecture: str
    scenario: str
    seeds: tuple[int, ...]
    requests: int
    successful_requests: int
    request_availability: float | None
    time_availability: float | None
    service_time_availability: Mapping[str, float]
    mean_latency: float | None
    p95_latency: float | None
    arrival_rate: float
    replicas_per_service: Mapping[str, int]
    fault_estimates: Mapping[str, FaultEstimate]

    @property
    def runs(self) -> int:
        return len(self.seeds)


def service_exposures(run: RunData) -> dict[str, ServiceExposure]:
    """Returns UP and DOWN time exposure and transition counts per service.

    Every host starts UP at time 0 and stays in its last state until the end
    of the run; replicas without any recorded event contribute their full
    duration as UP time.
    """
    hosts: dict[tuple[str, str], list[Fault]] = defaultdict(list)
    for fault in run.faults:
        hosts[(fault.service, fault.entity_id)].append(fault)

    services = sorted(
        {service for service, _ in hosts}
        | set(run.metadata.replicas_per_service),
        key=_service_sort_key,
    )
    exposures: dict[str, ServiceExposure] = {}
    for service in services:
        up_time = 0.0
        down_time = 0.0
        failures = 0
        repairs = 0
        seen_hosts = 0
        for (host_service, entity_id), events in hosts.items():
            if host_service != service:
                continue
            seen_hosts += 1
            ordered = sorted(events, key=lambda fault: fault.time)
            up = True
            segment_start = 0.0
            for event in ordered:
                if event.time < segment_start or event.time > run.duration:
                    raise ValueError(
                        f"Fault event outside [0, {run.duration}] for "
                        f"host {entity_id} ({service}): {event.time}"
                    )
                if event.event == "DOWN":
                    if not up:
                        raise ValueError(
                            f"Host {entity_id} ({service}) failed twice "
                            "in a row"
                        )
                    up_time += event.time - segment_start
                    failures += 1
                else:
                    if up:
                        raise ValueError(
                            f"Host {entity_id} ({service}) recovered "
                            "while up"
                        )
                    down_time += event.time - segment_start
                    repairs += 1
                segment_start = event.time
                up = not up
            remaining = run.duration - segment_start
            if up:
                up_time += remaining
            else:
                down_time += remaining

        replicas = run.metadata.replicas_per_service.get(service, seen_hosts)
        if replicas < seen_hosts:
            raise ValueError(
                f"Service {service} reports {seen_hosts} faulty hosts but "
                f"only {replicas} replicas"
            )
        up_time += (replicas - seen_hosts) * run.duration
        exposures[service] = ServiceExposure(
            up_time=up_time,
            down_time=down_time,
            failures=failures,
            repairs=repairs,
        )
    return exposures


def estimate_faults(runs: Sequence[RunData]) -> dict[str, FaultEstimate]:
    """Pools exposure across runs and estimates MTTF/MTTR (exponential MLE)."""
    up_time: dict[str, float] = defaultdict(float)
    down_time: dict[str, float] = defaultdict(float)
    failures: dict[str, int] = defaultdict(int)
    repairs: dict[str, int] = defaultdict(int)
    for run in runs:
        for service, exposure in service_exposures(run).items():
            up_time[service] += exposure.up_time
            down_time[service] += exposure.down_time
            failures[service] += exposure.failures
            repairs[service] += exposure.repairs

    estimates: dict[str, FaultEstimate] = {}
    for service in sorted(up_time, key=_service_sort_key):
        estimates[service] = FaultEstimate(
            service=service,
            mttf=(
                up_time[service] / failures[service]
                if failures[service] > 0
                else None
            ),
            mttr=(
                down_time[service] / repairs[service]
                if repairs[service] > 0
                else None
            ),
            failures=failures[service],
            repairs=repairs[service],
        )
    return estimates


def time_availability(
    faults: Sequence[Fault],
    replicas: Mapping[str, int],
    critical_services: Sequence[str],
    duration: float,
) -> TimeAvailability:
    """Computes the fraction of time each critical service and the whole
    critical chain have at least one replica up.

    The chain is available when every critical service has at least one
    replica up at the same time, which matches the series chain semantics.
    """
    if not math.isfinite(duration) or duration <= 0:
        raise ValueError("duration must be positive and finite")
    for service in critical_services:
        if replicas.get(service, 0) < 1:
            raise ValueError(f"replicas for {service} must be positive")

    events_by_service: dict[str, list[tuple[float, int]]] = {
        service: [] for service in critical_services
    }
    for fault in faults:
        if fault.service not in events_by_service:
            continue
        if fault.event == "DOWN":
            delta = 1
        elif fault.event == "UP":
            delta = -1
        else:
            raise ValueError(f"Unknown fault event: {fault.event!r}")
        events_by_service[fault.service].append(
            (min(fault.time, duration), delta)
        )

    event_stream: list[tuple[float, str, int]] = sorted(
        (
            (time, service, delta)
            for service, service_events in events_by_service.items()
            for time, delta in service_events
        ),
        # At equal timestamps DOWN (+1) is applied before UP (-1), so a
        # zero-length failure is accepted instead of looking like a recovery
        # while the host is still up.
        key=lambda event: (event[0], -event[2]),
    )

    down = {service: 0 for service in critical_services}
    up_time = {service: 0.0 for service in critical_services}
    chain_up_time = 0.0
    previous_time = 0.0
    index = 0
    while index < len(event_stream):
        current_time = event_stream[index][0]
        segment = current_time - previous_time
        if segment > 0:
            for service in critical_services:
                if down[service] < replicas[service]:
                    up_time[service] += segment
            if all(
                down[service] < replicas[service]
                for service in critical_services
            ):
                chain_up_time += segment
            previous_time = current_time
        while (
            index < len(event_stream)
            and event_stream[index][0] == current_time
        ):
            _, service, delta = event_stream[index]
            down[service] += delta
            if down[service] < 0:
                raise ValueError(
                    f"Host recovered while up in service {service}"
                )
            index += 1

    final_segment = duration - previous_time
    if final_segment > 0:
        for service in critical_services:
            if down[service] < replicas[service]:
                up_time[service] += final_segment
        if all(
            down[service] < replicas[service]
            for service in critical_services
        ):
            chain_up_time += final_segment

    return TimeAvailability(
        chain=chain_up_time / duration,
        per_service={
            service: up_time[service] / duration
            for service in critical_services
        },
    )


def request_availability(requests: Sequence[Request]) -> float | None:
    """Returns successful / total requests, or None when there are none."""
    if not requests:
        return None
    return sum(1 for request in requests if request.success) / len(requests)


def arrival_rate(runs: Sequence[RunData]) -> float:
    """Returns total requests divided by total simulated time."""
    if not runs:
        raise ValueError("at least one run is required")
    total_duration = math.fsum(run.duration for run in runs)
    if total_duration <= 0:
        raise ValueError("total simulated duration must be positive")
    total_requests = sum(len(run.requests) for run in runs)
    return total_requests / total_duration


def percentile(values: Sequence[float], percent: float) -> float | None:
    """Linear-interpolated percentile, or None for an empty sequence."""
    if not values:
        return None
    if not 0.0 <= percent <= 100.0:
        raise ValueError("percent must be in [0, 100]")
    ordered = sorted(values)
    if len(ordered) == 1:
        return ordered[0]
    rank = (percent / 100.0) * (len(ordered) - 1)
    lower = math.floor(rank)
    upper = math.ceil(rank)
    if lower == upper:
        return ordered[lower]
    weight = rank - lower
    return ordered[lower] * (1.0 - weight) + ordered[upper] * weight


def latency_stats(
    requests: Sequence[Request],
) -> tuple[float | None, float | None]:
    """Returns the mean and p95 latency of successful requests."""
    latencies = [
        request.latency for request in requests if request.success
    ]
    if not latencies:
        return None, None
    return statistics.fmean(latencies), percentile(latencies, 95.0)


def _metadata_signature(metadata: RunMetadata) -> tuple:
    """Configuration fields that must be identical across the seeds of a group."""
    return (
        metadata.architecture,
        metadata.scenario,
        metadata.duration,
        metadata.sampling_interval,
        tuple(sorted(metadata.replicas_per_service.items())),
        tuple(sorted(metadata.allocation_policies.items())),
        tuple(
            sorted(
                (service, params.mttf, params.mttr)
                for service, params in metadata.faults.items()
            )
        ),
        tuple(sorted(metadata.degradation.items())),
        tuple(sorted(metadata.hop_overhead.items())),
    )


def summarize_group(
    architecture: str,
    scenario: str,
    runs: Sequence[RunData],
) -> ScenarioSummary:
    """Aggregates the runs of one architecture/scenario group."""
    if not runs:
        raise ValueError("at least one run is required")
    for run in runs:
        if run.architecture != architecture or run.scenario != scenario:
            raise ValueError(
                f"Expected runs of {architecture}/{scenario}, got "
                f"{run.architecture}/{run.scenario}"
            )
    expected_signature = _metadata_signature(runs[0].metadata)
    for run in runs[1:]:
        if _metadata_signature(run.metadata) != expected_signature:
            raise ValueError(
                f"Runs of {architecture}/{scenario} mix different "
                f"configurations (seed {run.seed} differs from "
                f"seed {runs[0].seed})"
            )

    requests = [request for run in runs for request in run.requests]
    successful = [request for request in requests if request.success]
    critical_services = runs[0].metadata.critical_services
    replicas = runs[0].metadata.replicas_per_service

    total_duration = 0.0
    chain_up_time = 0.0
    service_up_time = {service: 0.0 for service in critical_services}
    for run in runs:
        metadata = run.metadata
        if metadata.critical_services != critical_services:
            raise ValueError("Runs disagree on critical services")
        availability = time_availability(
            run.faults,
            metadata.replicas_per_service,
            critical_services,
            metadata.duration,
        )
        total_duration += metadata.duration
        chain_up_time += availability.chain * metadata.duration
        for service, fraction in availability.per_service.items():
            service_up_time[service] += fraction * metadata.duration

    mean_latency, p95_latency = latency_stats(successful)
    return ScenarioSummary(
        architecture=architecture,
        scenario=scenario,
        seeds=tuple(sorted(run.seed for run in runs)),
        requests=len(requests),
        successful_requests=len(successful),
        request_availability=request_availability(requests),
        time_availability=(
            chain_up_time / total_duration
            if total_duration > 0
            else None
        ),
        service_time_availability=(
            {
                service: service_up_time[service] / total_duration
                for service in critical_services
            }
            if total_duration > 0
            else {}
        ),
        mean_latency=mean_latency,
        p95_latency=p95_latency,
        arrival_rate=arrival_rate(runs),
        replicas_per_service={service: replicas[service] for service in replicas},
        fault_estimates=estimate_faults(runs),
    )


def summarize_runs(runs: Sequence[RunData]) -> list[ScenarioSummary]:
    """Groups runs by (architecture, scenario) and summarizes each group.

    Groups are ordered by scenario and then architecture.
    """
    if not runs:
        raise ValueError("at least one run is required")
    groups: dict[tuple[str, str], list[RunData]] = {}
    for run in runs:
        groups.setdefault(
            (run.architecture, run.scenario), []
        ).append(run)

    def order(item: tuple[tuple[str, str], list[RunData]]) -> tuple[int, int]:
        architecture, scenario = item[0]
        scenario_index = (
            SCENARIOS.index(scenario)
            if scenario in SCENARIOS
            else len(SCENARIOS)
        )
        architecture_index = (
            ARCHITECTURES.index(architecture)
            if architecture in ARCHITECTURES
            else len(ARCHITECTURES)
        )
        return scenario_index, architecture_index

    return [
        summarize_group(architecture, scenario, group_runs)
        for (architecture, scenario), group_runs in sorted(
            groups.items(), key=order
        )
    ]


def _format_fraction(value: float | None) -> str:
    return "n/a" if value is None else f"{value * 100:.2f}%"


def _format_seconds(value: float | None) -> str:
    return "n/a" if value is None else f"{value:.2f} s"


def format_summary(summary: ScenarioSummary) -> str:
    """Renders a summary as a human-readable block."""
    lines = [
        f"=== {summary.architecture} / {summary.scenario} "
        f"({summary.runs} seed(s)) ===",
        f"requests: {summary.requests} total, "
        f"{summary.successful_requests} successful "
        f"(availability {_format_fraction(summary.request_availability)})",
        f"time availability (critical chain): "
        f"{_format_fraction(summary.time_availability)}",
        "  per service: "
        + ", ".join(
            f"{service} {_format_fraction(fraction)}"
            for service, fraction in summary.service_time_availability.items()
        ),
        f"latency: mean {_format_seconds(summary.mean_latency)}, "
        f"p95 {_format_seconds(summary.p95_latency)}",
        f"arrival rate: {summary.arrival_rate:.3f} requests/s",
    ]
    if summary.fault_estimates:
        lines.append("fault estimates (MTTF / MTTR):")
        for service, estimate in summary.fault_estimates.items():
            lines.append(
                f"  {service}: {_format_seconds(estimate.mttf)} / "
                f"{_format_seconds(estimate.mttr)} "
                f"({estimate.failures} failures, "
                f"{estimate.repairs} repairs)"
            )
    return "\n".join(lines)


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument(
        "--results",
        type=Path,
        default=DEFAULT_RESULTS_ROOT,
        help="results root directory",
    )
    args = parser.parse_args(argv)

    summaries = summarize_runs(load_runs(args.results))
    for summary in summaries:
        print(format_summary(summary))
        print()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
