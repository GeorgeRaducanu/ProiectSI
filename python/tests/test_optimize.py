"""Tests for optimize.py."""

from __future__ import annotations

import pytest

from estimate import FaultEstimate
from optimize import (
    baseline_cost,
    minimal_microservices_replicas,
    minimal_monolith_replicas,
    optimize_architecture,
    theoretical_availability,
)
from results_io import CRITICAL_SERVICES


def test_minimal_monolith_replicas() -> None:
    single = 60.0 / 65.0
    result = minimal_monolith_replicas(single, 0.999)
    assert result.replicas == {"monolith": 3}
    assert result.cost == 3
    assert result.availability >= 0.999
    with pytest.raises(ValueError):
        minimal_monolith_replicas(single, 0.999, max_replicas=2)
    with pytest.raises(ValueError):
        minimal_monolith_replicas(single, 0.0)
    with pytest.raises(ValueError):
        minimal_monolith_replicas(single, 0.999, cost_per_replica=0.0)


def test_minimal_microservices_replicas_for_baseline_profile() -> None:
    single = 60.0 / 65.0
    service_availability = {
        service: single for service in CRITICAL_SERVICES
    }
    result = minimal_microservices_replicas(
        service_availability, 0.999
    )
    assert sorted(result.replicas) == sorted(CRITICAL_SERVICES)
    assert sorted(result.replicas.values()) == [3, 3, 4, 4]
    assert result.cost == 14
    assert result.availability >= 0.999

    with pytest.raises(ValueError):
        minimal_microservices_replicas(
            service_availability, 0.999, max_replicas=3
        )


def test_minimal_microservices_replicas_allocates_more_to_weak_service() -> None:
    service_availability = {
        "catalog": 0.5,
        "cart": 0.99,
        "orders": 0.99,
        "payment": 0.99,
    }
    result = minimal_microservices_replicas(
        service_availability, 0.999, max_replicas=12
    )
    assert result.replicas["catalog"] > result.replicas["payment"]
    assert result.availability >= 0.999


def test_minimal_microservices_replicas_respects_weights() -> None:
    single = 60.0 / 65.0
    service_availability = {
        service: single for service in CRITICAL_SERVICES
    }
    unweighted = minimal_microservices_replicas(
        service_availability, 0.999
    )
    weights = {service: 2.0 for service in CRITICAL_SERVICES}
    weighted = minimal_microservices_replicas(
        service_availability, 0.999, weights=weights
    )
    assert weighted.cost == pytest.approx(2.0 * unweighted.cost)
    assert weighted.availability == pytest.approx(unweighted.availability)
    with pytest.raises(ValueError):
        minimal_microservices_replicas(
            service_availability, 0.999, weights={"catalog": 0.0}
        )


def test_minimal_microservices_replicas_weights_change_allocation() -> None:
    single = 60.0 / 65.0
    service_availability = {
        service: single for service in CRITICAL_SERVICES
    }
    result = minimal_microservices_replicas(
        service_availability,
        0.999,
        weights={"catalog": 1.0, "cart": 100.0, "orders": 100.0,
                 "payment": 100.0},
    )
    assert result.replicas == {
        "catalog": 4, "cart": 3, "orders": 3, "payment": 4,
    }
    assert result.cost == pytest.approx(4 + 100 * 3 + 100 * 3 + 100 * 4)


def test_optimize_architecture_uses_metadata(make_run) -> None:
    monolith = make_run(
        replicas={"monolith": 2}, mttf=60.0, mttr=5.0
    )
    result = optimize_architecture(monolith.metadata, target=0.999)
    assert result.replicas == {"monolith": 3}
    assert baseline_cost(monolith.metadata) == 2.0

    microservices = make_run(
        architecture="microservices",
        replicas={service: 2 for service in CRITICAL_SERVICES},
        mttf=60.0,
        mttr=5.0,
    )
    micro_result = optimize_architecture(
        microservices.metadata, target=0.999
    )
    assert sorted(micro_result.replicas.values()) == [3, 3, 4, 4]
    assert baseline_cost(microservices.metadata) == 8.0


def test_optimize_architecture_uses_estimated_faults(make_run) -> None:
    microservices = make_run(
        architecture="microservices",
        replicas={service: 2 for service in CRITICAL_SERVICES},
        mttf=60.0,
        mttr=5.0,
    )
    estimates = {
        "catalog": FaultEstimate("catalog", 54.03, 5.43, 1, 1),
        "cart": FaultEstimate("cart", 58.72, 4.49, 1, 1),
        "orders": FaultEstimate("orders", 59.08, 4.90, 1, 1),
        "payment": FaultEstimate("payment", 53.43, 5.55, 1, 1),
    }
    result = optimize_architecture(
        microservices.metadata,
        target=0.999,
        fault_estimates=estimates,
    )
    assert result.replicas == {
        "catalog": 4, "cart": 3, "orders": 3, "payment": 4,
    }
    assert result.cost == 14
    assert result.availability >= 0.999
    assert theoretical_availability(
        microservices.metadata, result.replicas, estimates
    ) == pytest.approx(result.availability)
    assert theoretical_availability(
        microservices.metadata, result.replicas
    ) >= 0.999
    nominal_result = optimize_architecture(
        microservices.metadata, target=0.999
    )
    assert nominal_result.replicas == {
        "catalog": 3, "cart": 3, "orders": 4, "payment": 4,
    }
