"""Tests for the empirical estimates in estimate.py."""

from __future__ import annotations

import pytest

from estimate import (
    arrival_rate,
    estimate_faults,
    latency_stats,
    percentile,
    request_availability,
    service_exposures,
    summarize_group,
    summarize_runs,
    time_availability,
)
from results_io import Fault, Request


def test_service_exposures_handles_censoring_and_silent_replicas(
    make_run,
) -> None:
    run = make_run(
        duration=20.0,
        replicas={"monolith": 2},
        faults=(
            Fault(5.0, "0", "monolith", "DOWN"),
            Fault(8.0, "0", "monolith", "UP"),
            Fault(12.0, "0", "monolith", "DOWN"),
        ),
    )

    exposure = service_exposures(run)["monolith"]

    # Host 0: up 0-5, down 5-8, up 8-12, down 12-20.
    # Host 1: no events, up for the whole run.
    assert exposure.up_time == pytest.approx(5.0 + 4.0 + 20.0)
    assert exposure.down_time == pytest.approx(3.0 + 8.0)
    assert exposure.failures == 2
    assert exposure.repairs == 1


def test_service_exposures_rejects_inconsistent_transitions(
    make_run,
) -> None:
    double_failure = make_run(
        faults=(Fault(1.0, "0", "monolith", "DOWN"),) * 2
    )
    with pytest.raises(ValueError):
        service_exposures(double_failure)

    recovery_while_up = make_run(
        faults=(Fault(1.0, "0", "monolith", "UP"),)
    )
    with pytest.raises(ValueError):
        service_exposures(recovery_while_up)


def test_estimate_faults_uses_exposure_over_transitions(make_run) -> None:
    runs = [
        make_run(
            seed=1,
            duration=20.0,
            replicas={"monolith": 1},
            faults=(
                Fault(4.0, "0", "monolith", "DOWN"),
                Fault(6.0, "0", "monolith", "UP"),
                Fault(16.0, "0", "monolith", "DOWN"),
            ),
        ),
        make_run(
            seed=2,
            duration=20.0,
            replicas={"monolith": 1},
            faults=(Fault(10.0, "0", "monolith", "DOWN"),),
        ),
    ]

    estimate = estimate_faults(runs)["monolith"]

    # Run 1: up 0-4 and 6-16, down 4-6 and 16-20.
    # Run 2: up 0-10, down 10-20.
    # Total up exposure 14 + 10 = 24 over 3 failures.
    # Total down exposure 6 + 10 = 16 over 1 repair.
    assert estimate.mttf == pytest.approx(24.0 / 3)
    assert estimate.mttr == pytest.approx(16.0)
    assert estimate.failures == 3
    assert estimate.repairs == 1
    assert estimate.availability == pytest.approx(8.0 / 24.0)


def test_time_availability_for_single_service_with_two_replicas() -> None:
    faults = (
        Fault(0.0, "0", "monolith", "DOWN"),
        Fault(10.0, "0", "monolith", "UP"),
        Fault(5.0, "1", "monolith", "DOWN"),
        Fault(15.0, "1", "monolith", "UP"),
    )
    availability = time_availability(
        faults, {"monolith": 2}, ("monolith",), 20.0
    )
    assert availability.chain == pytest.approx(0.75)
    assert availability.per_service["monolith"] == pytest.approx(0.75)


def test_time_availability_for_serial_chain() -> None:
    faults = (
        Fault(2.0, "0", "a", "DOWN"),
        Fault(4.0, "0", "a", "UP"),
        Fault(6.0, "0", "b", "DOWN"),
        Fault(8.0, "0", "b", "UP"),
    )
    availability = time_availability(
        faults, {"a": 1, "b": 1}, ("a", "b"), 10.0
    )
    assert availability.chain == pytest.approx(0.6)
    assert availability.per_service["a"] == pytest.approx(0.8)
    assert availability.per_service["b"] == pytest.approx(0.8)


def test_time_availability_ignores_trailing_downtime_correctly() -> None:
    faults = (Fault(4.0, "0", "monolith", "DOWN"),)
    availability = time_availability(
        faults, {"monolith": 1}, ("monolith",), 10.0
    )
    assert availability.chain == pytest.approx(0.4)


def test_time_availability_accepts_same_timestamp_down_and_up() -> None:
    faults = (
        Fault(5.0, "0", "monolith", "DOWN"),
        Fault(5.0, "0", "monolith", "UP"),
    )
    availability = time_availability(
        faults, {"monolith": 1}, ("monolith",), 10.0
    )
    assert availability.chain == pytest.approx(1.0)


def test_summarize_group_rejects_mixed_configurations(make_run) -> None:
    runs = [
        make_run(seed=1, replicas={"monolith": 1}),
        make_run(seed=2, replicas={"monolith": 2}),
    ]
    with pytest.raises(ValueError, match="different configurations"):
        summarize_group("monolith", "normal", runs)


def test_request_availability_and_latency_stats() -> None:
    requests = (
        Request(0, "monolith", 0.0, 2.0, True),
        Request(1, "monolith", 1.0, 4.0, False),
        Request(2, "monolith", 2.0, 5.0, True),
    )
    assert request_availability(requests) == pytest.approx(2 / 3)
    assert request_availability(()) is None
    mean, p95 = latency_stats(requests)
    assert mean == pytest.approx(2.5)
    assert p95 == pytest.approx(2.95)
    assert latency_stats(()) == (None, None)


def test_percentile_interpolates() -> None:
    assert percentile([], 95) is None
    assert percentile([5.0], 95) == 5.0
    assert percentile([1.0, 2.0, 3.0, 4.0], 50) == pytest.approx(2.5)
    assert percentile([1.0, 2.0, 3.0, 4.0], 0) == 1.0
    assert percentile([1.0, 2.0, 3.0, 4.0], 100) == 4.0
    with pytest.raises(ValueError):
        percentile([1.0], 101)


def test_arrival_rate_pools_requests_over_time(make_run) -> None:
    requests = (
        Request(0, "monolith", 1.0, 2.0, True),
        Request(1, "monolith", 2.0, 3.0, True),
        Request(2, "monolith", 3.0, 4.0, True),
    )
    runs = [
        make_run(duration=10.0, requests=requests[:2]),
        make_run(duration=10.0, requests=requests[2:]),
    ]
    assert arrival_rate(runs) == pytest.approx(3 / 20)


def test_summarize_runs_groups_and_orders(make_run) -> None:
    requests = (
        Request(0, "monolith", 1.0, 2.0, True),
        Request(1, "monolith", 3.0, 4.0, False),
    )
    runs = [
        make_run(
            architecture="monolith",
            scenario="peak",
            seed=2,
            requests=requests,
            faults=(Fault(5.0, "0", "monolith", "DOWN"),),
        ),
        make_run(
            architecture="monolith",
            scenario="normal",
            seed=1,
            requests=requests[:1],
        ),
    ]
    summaries = summarize_runs(runs)
    assert [(s.scenario, s.architecture) for s in summaries] == [
        ("normal", "monolith"),
        ("peak", "monolith"),
    ]
    peak = summaries[1]
    assert peak.seeds == (2,)
    assert peak.requests == 2
    assert peak.successful_requests == 1
    assert peak.request_availability == pytest.approx(0.5)
    assert peak.mean_latency == pytest.approx(1.0)
    assert peak.time_availability == pytest.approx(0.5)
    assert peak.replicas_per_service == {"monolith": 1}
    assert peak.fault_estimates["monolith"].mttf == pytest.approx(5.0)
