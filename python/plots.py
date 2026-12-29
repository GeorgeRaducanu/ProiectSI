"""Generates the comparative figures from the simulation results.

Figures are written as PNG files under ``figures/`` (light theme, default
validated categorical palette):

* ``availability_by_scenario.png`` - measured request and time availability
  for monolith vs microservices in every scenario;
* ``theory_vs_measured.png`` - theoretical availability against the measured
  availability per scenario and architecture;
* ``latency_by_scenario.png`` - mean and p95 latency of successful requests;
* ``availability_vs_replicas.png`` - theoretical availability as a function of
  the replicas per service;
* ``optimization_before_after.png`` - measured availability before and after
  the optimization, when verification runs exist.
"""

from __future__ import annotations

import argparse
from collections.abc import Callable, Mapping, Sequence
from pathlib import Path

import matplotlib

matplotlib.use("Agg")

import matplotlib.pyplot as plt  # noqa: E402
from matplotlib.lines import Line2D  # noqa: E402
from matplotlib.ticker import MultipleLocator  # noqa: E402

from estimate import ScenarioSummary, summarize_runs  # noqa: E402
from model import (  # noqa: E402
    microservices_availability,
    monolith_availability,
    theoretical_from_metadata,
    vm_availability,
)
from results_io import (  # noqa: E402
    ARCHITECTURES,
    CRITICAL_SERVICES,
    DEFAULT_RESULTS_ROOT,
    MONOLITH_SERVICE,
    SCENARIOS,
    RunMetadata,
    load_runs,
)

# Reference palette (validated categorical slots 1-3, light theme).
SERIES_BLUE = "#257de0"
SERIES_ORANGE = "#f47230"
SERIES_AQUA = "#00b894"
ARCHITECTURE_COLORS = {
    "monolith": SERIES_BLUE,
    "microservices": SERIES_ORANGE,
}
SURFACE = "#ffffff"
TEXT_PRIMARY = "#191919"
TEXT_SECONDARY = "#666666"
GRID_COLOR = "#e7e7e7"
BASELINE_COLOR = "#c2c2c2"

plt.rcParams.update(
    {
        "font.family": "sans-serif",
        "font.sans-serif": ["Segoe UI", "DejaVu Sans", "Arial"],
        "text.color": TEXT_PRIMARY,
        "axes.edgecolor": BASELINE_COLOR,
        "axes.labelcolor": TEXT_SECONDARY,
        "axes.titlecolor": TEXT_PRIMARY,
        "xtick.color": TEXT_SECONDARY,
        "ytick.color": TEXT_SECONDARY,
        "axes.linewidth": 0.8,
        "figure.facecolor": SURFACE,
        "axes.facecolor": SURFACE,
        "savefig.facecolor": SURFACE,
    }
)


def _clean_axes(ax: plt.Axes, grid_axis: str = "y") -> None:
    ax.spines["top"].set_visible(False)
    ax.spines["right"].set_visible(False)
    ax.spines["left"].set_color(BASELINE_COLOR)
    ax.spines["bottom"].set_color(BASELINE_COLOR)
    ax.tick_params(
        axis="both", colors=TEXT_SECONDARY, labelsize=9, length=0
    )
    ax.grid(axis=grid_axis, color=GRID_COLOR, linewidth=0.8, linestyle="-")
    ax.set_axisbelow(True)


def _title(fig: plt.Figure, title: str, subtitle: str) -> None:
    fig.suptitle(
        title,
        x=0.012,
        y=0.98,
        ha="left",
        fontsize=13,
        fontweight="semibold",
        color=TEXT_PRIMARY,
    )
    fig.text(
        0.012,
        0.925,
        subtitle,
        ha="left",
        fontsize=9,
        color=TEXT_SECONDARY,
    )


def _figure_legend(fig: plt.Figure, handles: Sequence[Line2D]) -> None:
    legend = fig.legend(
        handles=list(handles),
        loc="upper right",
        bbox_to_anchor=(0.99, 0.995),
        ncol=len(handles),
        frameon=False,
        fontsize=9,
        handlelength=1.4,
        columnspacing=1.6,
        borderaxespad=0.0,
    )
    for text in legend.get_texts():
        text.set_color(TEXT_PRIMARY)


def _marker_handle(
    color: str, marker: str, label: str
) -> Line2D:
    return Line2D(
        [0],
        [0],
        linestyle="none",
        marker=marker,
        markersize=7,
        markerfacecolor=color,
        markeredgecolor=SURFACE,
        markeredgewidth=1.2,
        label=label,
    )


def _legend_patch(color: str, label: str) -> Line2D:
    return Line2D(
        [0],
        [0],
        linestyle="none",
        marker="s",
        markersize=8,
        markerfacecolor=color,
        markeredgecolor="none",
        label=label,
    )


def _group_offsets(count: int, width: float, gap: float = 0.02) -> list[float]:
    total = count * width + (count - 1) * gap
    return [
        -total / 2 + width / 2 + index * (width + gap)
        for index in range(count)
    ]


def _label_bars(
    ax: plt.Axes,
    bars: Sequence[plt.Rectangle],
    values: Sequence[float],
    suffix: str,
    digits: int = 1,
    fontsize: float = 8,
) -> None:
    for bar, value in zip(bars, values):
        ax.annotate(
            f"{value:.{digits}f}{suffix}",
            xy=(bar.get_x() + bar.get_width() / 2, bar.get_height()),
            xytext=(0, 3),
            textcoords="offset points",
            ha="center",
            va="bottom",
            fontsize=fontsize,
            color=TEXT_PRIMARY,
        )


def _save(fig: plt.Figure, path: Path, top: float = 0.84) -> Path:
    fig.tight_layout(rect=(0.0, 0.0, 1.0, top))
    fig.savefig(path, dpi=160)
    plt.close(fig)
    return path


def plot_availability_by_scenario(
    summaries: Sequence[ScenarioSummary], output_dir: Path
) -> Path:
    by_key = {
        (summary.scenario, summary.architecture): summary
        for summary in summaries
    }
    architectures = [
        architecture
        for architecture in ARCHITECTURES
        if any(
            (scenario, architecture) in by_key for scenario in SCENARIOS
        )
    ]
    scenarios = [
        scenario
        for scenario in SCENARIOS
        if any(
            (scenario, architecture) in by_key
            for architecture in architectures
        )
    ]
    panels: list[
        tuple[str, str, Callable[[ScenarioSummary], float | None]]
    ] = [
        (
            "Request-based availability",
            "successful / total requests (%)",
            lambda summary: summary.request_availability,
        ),
        (
            "Time-based availability",
            "critical chain up time (%)",
            lambda summary: summary.time_availability,
        ),
    ]

    fig, axes = plt.subplots(1, 2, figsize=(12.5, 4.5))
    positions = list(range(len(scenarios)))
    width = 0.21
    offsets = _group_offsets(len(architectures), width)

    for ax, (title, ylabel, getter) in zip(axes, panels):
        for architecture, offset in zip(architectures, offsets):
            values = []
            for scenario in scenarios:
                summary = by_key.get((scenario, architecture))
                value = None if summary is None else getter(summary)
                values.append(0.0 if value is None else value * 100.0)
            bars = ax.bar(
                [position + offset for position in positions],
                values,
                width=width,
                color=ARCHITECTURE_COLORS[architecture],
                edgecolor="none",
                zorder=3,
            )
            _label_bars(ax, bars, values, "%", fontsize=7.5)
        ax.set_xticks(positions)
        ax.set_xticklabels(scenarios)
        ax.set_title(
            title,
            loc="left",
            fontsize=11,
            fontweight="semibold",
            color=TEXT_PRIMARY,
            pad=8,
        )
        ax.set_ylabel(ylabel, fontsize=9)
        ax.set_ylim(0, 112)
        ax.yaxis.set_major_locator(MultipleLocator(20))
        _clean_axes(ax)

    runs = summaries[0].runs
    _title(
        fig,
        "Measured availability by scenario and architecture",
        f"{runs} seeds aggregated per group; baseline replicas per service.",
    )
    _figure_legend(
        fig,
        [
            _legend_patch(ARCHITECTURE_COLORS[architecture], architecture)
            for architecture in architectures
        ],
    )
    return _save(fig, output_dir / "availability_by_scenario.png")


def plot_theory_vs_measured(
    summaries: Sequence[ScenarioSummary],
    metadata_by_group: Mapping[tuple[str, str], RunMetadata],
    output_dir: Path,
) -> Path:
    by_key = {
        (summary.scenario, summary.architecture): summary
        for summary in summaries
    }
    architectures = [
        architecture
        for architecture in ARCHITECTURES
        if any(
            (scenario, architecture) in by_key for scenario in SCENARIOS
        )
    ]
    scenarios = [
        scenario
        for scenario in SCENARIOS
        if any(
            (scenario, architecture) in by_key
            for architecture in architectures
        )
    ]
    rows = [
        (scenario, architecture)
        for scenario in scenarios
        for architecture in architectures
        if (scenario, architecture) in by_key
    ]

    fig, ax = plt.subplots(figsize=(10, 4.8))
    theory_color = SERIES_BLUE
    request_color = SERIES_ORANGE
    time_color = SERIES_AQUA
    positions = list(range(len(rows)))
    # Small vertical offsets keep the three metrics of a row legible even
    # when their values are nearly identical.
    metric_offsets = (-0.17, 0.0, 0.17)

    for position, (scenario, architecture) in zip(positions, rows):
        summary = by_key[(scenario, architecture)]
        metadata = metadata_by_group[(architecture, scenario)]
        theory = theoretical_from_metadata(metadata) * 100.0
        markers = [
            (theory, theory_color, "o"),
            (
                None
                if summary.request_availability is None
                else summary.request_availability * 100.0,
                request_color,
                "s",
            ),
            (
                None
                if summary.time_availability is None
                else summary.time_availability * 100.0,
                time_color,
                "D",
            ),
        ]
        for (value, color, marker), offset in zip(
            markers, metric_offsets
        ):
            if value is None:
                continue
            ax.scatter(
                [value],
                [position + offset],
                s=56,
                color=color,
                marker=marker,
                edgecolors=SURFACE,
                linewidths=1.4,
                zorder=3,
            )

    ax.set_yticks(positions)
    ax.set_yticklabels(
        [f"{scenario} · {architecture}" for scenario, architecture in rows]
    )
    ax.set_ylim(len(rows) - 0.4, -0.6)
    ax.set_xlim(50, 102)
    ax.set_xlabel("availability (%)", fontsize=9)
    ax.xaxis.set_major_locator(MultipleLocator(10))
    _clean_axes(ax, grid_axis="x")
    runs = summaries[0].runs
    _title(
        fig,
        "Theoretical vs measured availability",
        "Theory uses the configured MTTF/MTTR and replica counts; measured "
        f"values aggregate {runs} seeds.",
    )
    _figure_legend(
        fig,
        [
            _marker_handle(theory_color, "o", "theory (configured)"),
            _marker_handle(request_color, "s", "measured · requests"),
            _marker_handle(time_color, "D", "measured · time"),
        ],
    )
    return _save(fig, output_dir / "theory_vs_measured.png")


def plot_latency_by_scenario(
    summaries: Sequence[ScenarioSummary], output_dir: Path
) -> Path:
    by_key = {
        (summary.scenario, summary.architecture): summary
        for summary in summaries
    }
    architectures = [
        architecture
        for architecture in ARCHITECTURES
        if any(
            (scenario, architecture) in by_key for scenario in SCENARIOS
        )
    ]
    scenarios = [
        scenario
        for scenario in SCENARIOS
        if any(
            (scenario, architecture) in by_key
            for architecture in architectures
        )
    ]
    panels: list[
        tuple[str, str, Callable[[ScenarioSummary], float | None]]
    ] = [
        (
            "Mean latency",
            "mean latency of successful requests (s)",
            lambda summary: summary.mean_latency,
        ),
        (
            "Tail latency",
            "p95 latency of successful requests (s)",
            lambda summary: summary.p95_latency,
        ),
    ]

    fig, axes = plt.subplots(1, 2, figsize=(10, 4.4))
    positions = list(range(len(scenarios)))
    width = 0.21
    offsets = _group_offsets(len(architectures), width)

    for ax, (title, ylabel, getter) in zip(axes, panels):
        max_value = 0.0
        for architecture, offset in zip(architectures, offsets):
            values = []
            for scenario in scenarios:
                summary = by_key.get((scenario, architecture))
                value = None if summary is None else getter(summary)
                values.append(0.0 if value is None else value)
            bars = ax.bar(
                [position + offset for position in positions],
                values,
                width=width,
                color=ARCHITECTURE_COLORS[architecture],
                edgecolor="none",
                zorder=3,
            )
            _label_bars(ax, bars, values, "s", digits=2)
            max_value = max(max_value, *values)
        ax.set_xticks(positions)
        ax.set_xticklabels(scenarios)
        ax.set_title(
            title,
            loc="left",
            fontsize=11,
            fontweight="semibold",
            color=TEXT_PRIMARY,
            pad=8,
        )
        ax.set_ylabel(ylabel, fontsize=9)
        ax.set_ylim(0, max(1.0, max_value * 1.22))
        _clean_axes(ax)

    _title(
        fig,
        "Request latency by scenario and architecture",
        "Latency of successful requests; degraded replicas slow the "
        "monolith and the microservice chain.",
    )
    _figure_legend(
        fig,
        [
            _legend_patch(ARCHITECTURE_COLORS[architecture], architecture)
            for architecture in architectures
        ],
    )
    return _save(fig, output_dir / "latency_by_scenario.png")


def plot_availability_vs_replicas(
    monolith_metadata: RunMetadata,
    microservices_metadata: RunMetadata,
    output_dir: Path,
) -> Path:
    monolith_params = monolith_metadata.faults[MONOLITH_SERVICE]
    monolith_vm = vm_availability(
        monolith_params.mttf, monolith_params.mttr
    )
    service_availability = {
        service: vm_availability(
            microservices_metadata.faults[service].mttf,
            microservices_metadata.faults[service].mttr,
        )
        for service in CRITICAL_SERVICES
    }

    replicas = list(range(1, 7))
    monolith_curve = [
        100.0 * monolith_availability(monolith_vm, count)
        for count in replicas
    ]
    microservices_curve = [
        100.0
        * microservices_availability(
            service_availability,
            {service: count for service in CRITICAL_SERVICES},
        )
        for count in replicas
    ]

    fig, ax = plt.subplots(figsize=(9.2, 4.6))
    ax.axhline(
        99.9,
        color=TEXT_SECONDARY,
        linewidth=1.5,
        linestyle=(0, (6, 4)),
        zorder=1,
    )
    ax.text(
        0.015,
        99.9,
        "target 99.9%",
        transform=ax.get_yaxis_transform(),
        ha="left",
        va="bottom",
        fontsize=8.5,
        color=TEXT_SECONDARY,
    )
    ax.plot(
        replicas,
        monolith_curve,
        color=ARCHITECTURE_COLORS["monolith"],
        linewidth=2,
        marker="o",
        markersize=5.5,
        markeredgecolor=SURFACE,
        markeredgewidth=1.2,
        zorder=3,
        label="monolith",
    )
    ax.plot(
        replicas,
        microservices_curve,
        color=ARCHITECTURE_COLORS["microservices"],
        linewidth=2,
        marker="s",
        markersize=5.5,
        markeredgecolor=SURFACE,
        markeredgewidth=1.2,
        zorder=3,
        label="microservices",
    )
    ax.set_xticks(replicas)
    ax.set_xlabel("replicas per group / per critical service", fontsize=9)
    ax.set_ylabel("theoretical availability (%)", fontsize=9)
    ax.set_ylim(65, 102)
    ax.yaxis.set_major_locator(MultipleLocator(5))
    _clean_axes(ax)
    _title(
        fig,
        "Theoretical availability vs replicas",
        f"normal profile: A_vm = {monolith_vm * 100:.2f}%; microservices = "
        "4 critical services, n replicas each.",
    )
    _figure_legend(
        fig,
        [
            _marker_handle(
                ARCHITECTURE_COLORS["monolith"], "o", "monolith"
            ),
            _marker_handle(
                ARCHITECTURE_COLORS["microservices"], "s", "microservices"
            ),
        ],
    )
    return _save(fig, output_dir / "availability_vs_replicas.png")


def plot_optimization_before_after(
    summaries: Sequence[ScenarioSummary],
    verification_root: Path,
    scenario: str,
    output_dir: Path,
) -> Path | None:
    if not verification_root.is_dir():
        return None
    try:
        verification_runs = load_runs(
            verification_root, scenario=scenario
        )
    except FileNotFoundError:
        return None
    after_by_arch = {
        summary.architecture: summary
        for summary in summarize_runs(verification_runs)
    }
    before_by_arch = {
        summary.architecture: summary
        for summary in summaries
        if summary.scenario == scenario
    }
    architectures = [
        architecture
        for architecture in ARCHITECTURES
        if architecture in before_by_arch
        and architecture in after_by_arch
    ]
    if not architectures:
        return None

    panels: list[
        tuple[str, str, Callable[[ScenarioSummary], float | None]]
    ] = [
        (
            "Request-based availability",
            "successful / total requests (%)",
            lambda summary: summary.request_availability,
        ),
        (
            "Time-based availability",
            "critical chain up time (%)",
            lambda summary: summary.time_availability,
        ),
    ]
    baseline_color = SERIES_BLUE
    optimized_color = SERIES_ORANGE

    fig, axes = plt.subplots(1, 2, figsize=(9.6, 4.4))
    positions = list(range(len(architectures)))
    width = 0.21
    offsets = _group_offsets(2, width)
    for ax, (title, ylabel, getter) in zip(axes, panels):
        series = [
            (
                "baseline",
                baseline_color,
                offsets[0],
                lambda architecture: getter(
                    before_by_arch[architecture]
                ),
            ),
            (
                "optimized",
                optimized_color,
                offsets[1],
                lambda architecture: getter(after_by_arch[architecture]),
            ),
        ]
        for label, color, offset, value_for in series:
            values = []
            for architecture in architectures:
                value = value_for(architecture)
                values.append(0.0 if value is None else value * 100.0)
            bars = ax.bar(
                [position + offset for position in positions],
                values,
                width=width,
                color=color,
                edgecolor="none",
                zorder=3,
                label=label,
            )
            _label_bars(ax, bars, values, "%")
        ax.set_xticks(positions)
        ax.set_xticklabels(architectures)
        ax.set_title(
            title,
            loc="left",
            fontsize=11,
            fontweight="semibold",
            color=TEXT_PRIMARY,
            pad=8,
        )
        ax.set_ylabel(ylabel, fontsize=9)
        ax.set_ylim(0, 112)
        ax.yaxis.set_major_locator(MultipleLocator(20))
        _clean_axes(ax)

    _title(
        fig,
        "Optimization before vs after",
        f"{scenario} scenario, target availability >= 99.9%; measured "
        "before and after applying the optimal replica counts.",
    )
    _figure_legend(
        fig,
        [
            _legend_patch(baseline_color, "baseline"),
            _legend_patch(optimized_color, "optimized"),
        ],
    )
    return _save(fig, output_dir / "optimization_before_after.png")


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument(
        "--results",
        type=Path,
        default=DEFAULT_RESULTS_ROOT,
        help="results root directory",
    )
    parser.add_argument(
        "--output",
        type=Path,
        default=Path("figures"),
        help="directory for generated figures",
    )
    parser.add_argument(
        "--verify-results",
        type=Path,
        default=Path("target/optimization-verify"),
        help="verification results root produced by optimize.py --verify",
    )
    parser.add_argument(
        "--optimization-scenario",
        default="normal",
        help="scenario of the optimization verification runs",
    )
    args = parser.parse_args(argv)

    runs = load_runs(args.results)
    summaries = summarize_runs(runs)
    metadata_by_group: dict[tuple[str, str], RunMetadata] = {}
    for run in runs:
        metadata_by_group.setdefault(
            (run.architecture, run.scenario), run.metadata
        )

    output_dir = args.output
    output_dir.mkdir(parents=True, exist_ok=True)
    written: list[Path] = []
    written.append(
        plot_availability_by_scenario(summaries, output_dir)
    )
    written.append(
        plot_theory_vs_measured(summaries, metadata_by_group, output_dir)
    )
    written.append(plot_latency_by_scenario(summaries, output_dir))

    monolith_metadata = metadata_by_group.get(("monolith", "normal"))
    microservices_metadata = metadata_by_group.get(
        ("microservices", "normal")
    )
    if monolith_metadata is not None and microservices_metadata is not None:
        written.append(
            plot_availability_vs_replicas(
                monolith_metadata, microservices_metadata, output_dir
            )
        )
    optimization_figure = plot_optimization_before_after(
        summaries,
        args.verify_results,
        args.optimization_scenario,
        output_dir,
    )
    if optimization_figure is not None:
        written.append(optimization_figure)
    else:
        print(
            "Optimization verification results not found under "
            f"{args.verify_results}; run optimize.py --verify first."
        )
    for path in written:
        print(f"Wrote {path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
