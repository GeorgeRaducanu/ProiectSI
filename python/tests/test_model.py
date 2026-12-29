"""Tests for the theoretical availability formulas."""

from __future__ import annotations

import pytest

from estimate import FaultEstimate, ScenarioSummary
from model import (
    microservices_availability,
    monolith_availability,
    replicated_availability,
    theoretical_from_estimates,
    theoretical_from_metadata,
    vm_availability,
)
from results_io import CRITICAL_SERVICES


def test_vm_availability_is_mttf_over_mttf_plus_mttr() -> None:
    assert vm_availability(60.0, 5.0) == pytest.approx(60.0 / 65.0)
    assert vm_availability(20.0, 10.0) == pytest.approx(2.0 / 3.0)


@pytest.mark.parametrize("mttf,mttr", [(0.0, 5.0), (60.0, 0.0), (-1.0, 5.0)])
def test_vm_availability_rejects_non_positive_values(
    mttf: float, mttr: float
) -> None:
    with pytest.raises(ValueError):
        vm_availability(mttf, mttr)


def test_replicated_availability_formula() -> None:
    single = 60.0 / 65.0
    assert replicated_availability(single, 1) == pytest.approx(single)
    assert monolith_availability(single, 2) == pytest.approx(
        1.0 - (1.0 - single) ** 2
    )
    assert monolith_availability(single, 3) == pytest.approx(
        1.0 - (1.0 - single) ** 3
    )
    with pytest.raises(ValueError):
        replicated_availability(single, 0)
    with pytest.raises(ValueError):
        replicated_availability(1.2, 2)


def test_microservices_availability_is_product_of_services() -> None:
    per_service = {service: 60.0 / 65.0 for service in CRITICAL_SERVICES}
    replicas = {service: 2 for service in CRITICAL_SERVICES}
    expected = (1.0 - (1.0 - 60.0 / 65.0) ** 2) ** len(CRITICAL_SERVICES)
    assert microservices_availability(per_service, replicas) == pytest.approx(
        expected
    )
    with pytest.raises(KeyError):
        microservices_availability({}, replicas)
    with pytest.raises(KeyError):
        microservices_availability(per_service, {})


def test_theoretical_from_metadata(make_run) -> None:
    monolith = make_run(replicas={"monolith": 2})
    assert theoretical_from_metadata(monolith.metadata) == pytest.approx(
        1.0 - (1.0 - 60.0 / 65.0) ** 2
    )

    microservices = make_run(
        architecture="microservices",
        replicas={service: 2 for service in CRITICAL_SERVICES},
    )
    assert theoretical_from_metadata(
        microservices.metadata
    ) == pytest.approx((1.0 - (1.0 - 60.0 / 65.0) ** 2) ** 4)


def test_theoretical_from_estimates_uses_estimated_fault_parameters() -> None:
    summary = ScenarioSummary(
        architecture="monolith",
        scenario="normal",
        seeds=(1,),
        requests=0,
        successful_requests=0,
        request_availability=None,
        time_availability=None,
        service_time_availability={},
        mean_latency=None,
        p95_latency=None,
        arrival_rate=0.0,
        replicas_per_service={"monolith": 2},
        fault_estimates={
            "monolith": FaultEstimate("monolith", 30.0, 10.0, 4, 4)
        },
    )
    expected = 1.0 - (1.0 - 30.0 / 40.0) ** 2
    assert theoretical_from_estimates(summary) == pytest.approx(expected)


def test_theoretical_from_estimates_returns_none_without_mttr() -> None:
    summary = ScenarioSummary(
        architecture="monolith",
        scenario="normal",
        seeds=(1,),
        requests=0,
        successful_requests=0,
        request_availability=None,
        time_availability=None,
        service_time_availability={},
        mean_latency=None,
        p95_latency=None,
        arrival_rate=0.0,
        replicas_per_service={"monolith": 1},
        fault_estimates={
            "monolith": FaultEstimate("monolith", 30.0, None, 4, 0)
        },
    )
    assert theoretical_from_estimates(summary) is None
