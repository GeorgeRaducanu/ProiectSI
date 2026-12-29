"""Shared pytest fixtures for the analysis tests."""

from __future__ import annotations

from pathlib import Path

import pytest

from results_io import (
    ALL_SERVICES,
    CRITICAL_SERVICES,
    MONOLITH_SERVICE,
    Fault,
    Request,
    RunData,
    RunMetadata,
    ServiceFaultParams,
)


@pytest.fixture
def make_run():
    """Builds in-memory RunData objects for tests."""

    def factory(
        *,
        architecture: str = "monolith",
        scenario: str = "normal",
        seed: int = 1,
        duration: float = 10.0,
        replicas: dict[str, int] | None = None,
        mttf: float = 60.0,
        mttr: float = 5.0,
        faults: tuple[Fault, ...] = (),
        requests: tuple[Request, ...] = (),
    ) -> RunData:
        if replicas is None:
            replicas = (
                {MONOLITH_SERVICE: 1}
                if architecture == "monolith"
                else {service: 1 for service in ALL_SERVICES}
            )
        services = list(replicas)
        metadata = RunMetadata(
            architecture=architecture,
            scenario=scenario,
            seed=seed,
            duration=duration,
            sampling_interval=1.0,
            replicas_per_service=replicas,
            allocation_policies={
                service: "round-robin" for service in services
            },
            faults={
                service: ServiceFaultParams(mttf=mttf, mttr=mttr)
                for service in services
            },
            degradation={"degradedReplicas": 0, "mipsFactor": 1.0},
            hop_overhead={"lengthFactor": 0.05, "delaySeconds": 0.0},
            shop={
                "catalog": 200,
                "cart": 100,
                "orders": 300,
                "payment": 400,
                "notification": 100,
            },
        )
        return RunData(
            directory=Path("."),
            metadata=metadata,
            requests=tuple(requests),
            samples=(),
            faults=tuple(faults),
        )

    return factory


@pytest.fixture
def services():
    return {
        "all": ALL_SERVICES,
        "critical": CRITICAL_SERVICES,
        "monolith": MONOLITH_SERVICE,
    }
