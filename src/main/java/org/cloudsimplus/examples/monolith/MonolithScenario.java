package org.cloudsimplus.examples.monolith;

import org.cloudsimplus.brokers.DatacenterBroker;
import org.cloudsimplus.brokers.DatacenterBrokerSimple;
import org.cloudsimplus.cloudlets.Cloudlet;
import org.cloudsimplus.cloudlets.CloudletAbstract;
import org.cloudsimplus.cloudlets.CloudletSimple;
import org.cloudsimplus.core.CloudSimPlus;
import org.cloudsimplus.datacenters.DatacenterSimple;
import org.cloudsimplus.examples.common.ArrivalDispatcher;
import org.cloudsimplus.examples.common.DegradationConfig;
import org.cloudsimplus.examples.common.FaultConfig;
import org.cloudsimplus.examples.common.HostFaultInjector;
import org.cloudsimplus.examples.common.MetricsCollector;
import org.cloudsimplus.examples.common.PeriodicSampler;
import org.cloudsimplus.examples.common.Scenario;
import org.cloudsimplus.examples.common.ScenarioConfig;
import org.cloudsimplus.examples.common.ShopConfig;
import org.cloudsimplus.examples.common.WorkloadGenerator;
import org.cloudsimplus.hosts.Host;
import org.cloudsimplus.hosts.HostSimple;
import org.cloudsimplus.resources.CoreCapacity;
import org.cloudsimplus.utilizationmodels.UtilizationModelDynamic;
import org.cloudsimplus.vms.Vm;
import org.cloudsimplus.vms.VmSimple;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Monolithic scenario of the online shop.
 *
 * <p>A critical request runs as a single Cloudlet whose length is the sum of
 * Catalog, Cart, Orders and Payment. After a successful request, a separate
 * non-critical Notification Cloudlet is submitted to the same replica group;
 * its failure never invalidates the request. Every replica is placed on a
 * dedicated Host so host failures are independent.</p>
 */
public final class MonolithScenario implements Scenario {
    public static final String ARCHITECTURE = "monolith";
    public static final String SERVICE = "monolith";
    private static final String ROUND_ROBIN_POLICY = "round-robin";
    private static final String LEAST_LOADED_POLICY = "least-loaded";

    private static final int CLOUDLET_CORES = 1;
    private static final long CLOUDLET_SIZE = 1_024;
    private static final double CPU_UTILIZATION = 0.5;

    /**
     * RAM and bandwidth are kept low so they do not become an unplanned
     * bottleneck; request cost is driven by CPU length.
     */
    private static final double RESOURCE_UTILIZATION = 0.1;

    private static final int VM_CORES = 2;
    private static final long VM_CORE_MIPS = 1_000;
    private static final long VM_RAM = 4_096;
    private static final long VM_BW = 10_000;
    private static final long VM_STORAGE = 10_000;

    /**
     * A Host has the capacity of one full VM and every VM requires all of the
     * Host's cores, so each replica is placed on its own Host and host
     * failures are independent even when a replica is degraded.
     */
    private static final CoreCapacity HOST_CAPACITY =
        new CoreCapacity(VM_CORES, VM_CORE_MIPS);

    private final ScenarioConfig config;
    private final WorkloadGenerator workloadGenerator;
    private final MetricsCollector metricsCollector;
    private final FaultConfig faultConfig;
    private final ShopConfig shopConfig;
    private final DegradationConfig degradation;
    private final String allocationPolicy;
    private CloudSimPlus simulation;
    private DatacenterBroker broker;
    private List<Host> hosts;
    private List<Vm> vms;
    private long nextRequestId;
    private int roundRobinIndex;

    public MonolithScenario(
        final ScenarioConfig config,
        final WorkloadGenerator workloadGenerator,
        final MetricsCollector metricsCollector,
        final FaultConfig faultConfig,
        final ShopConfig shopConfig) {
        this(config, workloadGenerator, metricsCollector, faultConfig,
            shopConfig, DegradationConfig.NONE);
    }

    public MonolithScenario(
        final ScenarioConfig config,
        final WorkloadGenerator workloadGenerator,
        final MetricsCollector metricsCollector,
        final FaultConfig faultConfig,
        final ShopConfig shopConfig,
        final DegradationConfig degradation) {
        this.config = Objects.requireNonNull(config, "config");
        this.workloadGenerator = Objects.requireNonNull(
            workloadGenerator, "workloadGenerator");
        this.metricsCollector = Objects.requireNonNull(
            metricsCollector, "metricsCollector");
        this.faultConfig = Objects.requireNonNull(faultConfig, "faultConfig");
        this.shopConfig = Objects.requireNonNull(shopConfig, "shopConfig");
        this.degradation = Objects.requireNonNull(degradation, "degradation");
        if (!ARCHITECTURE.equals(config.architecture())) {
            throw new IllegalArgumentException(
                "config architecture must be " + ARCHITECTURE);
        }
        final var policy =
            config.allocationPolicyFor(SERVICE).toLowerCase(Locale.ROOT);
        if (!ROUND_ROBIN_POLICY.equals(policy)
            && !LEAST_LOADED_POLICY.equals(policy)) {
            throw new IllegalArgumentException(
                "allocationPolicy must be " + ROUND_ROBIN_POLICY
                    + " or " + LEAST_LOADED_POLICY);
        }
        this.allocationPolicy = policy;
    }

    @Override
    public void setup() {
        nextRequestId = 0;
        roundRobinIndex = -1;
        simulation = new CloudSimPlus();
        final var replicas = config.replicasPerService()
            .getOrDefault(SERVICE, 1);
        hosts = createHosts(replicas);
        DatacenterSimple.of(simulation, hosts);

        broker = new DatacenterBrokerSimple(simulation);
        // Requests keep arriving after a full outage, so the broker must not
        // shut down while every replica is unavailable.
        broker.setShutdownWhenIdle(false);
        broker.setVmMapper(
            LEAST_LOADED_POLICY.equals(allocationPolicy)
                ? this::selectLeastLoadedVm
                : this::selectRoundRobinVm);
        vms = createVms(replicas);
        broker.submitVmList(vms);

        new HostFaultInjector(
            simulation,
            hosts.stream()
                .map(host -> new HostFaultInjector.Target(host, SERVICE))
                .toList(),
            faultConfig,
            config.seed(),
            config.duration(),
            metricsCollector,
            target -> onHostDown(target.host()),
            target -> onHostUp(target.host()));
        new ArrivalDispatcher(
            simulation,
            workloadGenerator.generate(config),
            this::onArrival);
        new PeriodicSampler(
            simulation,
            config.samplingInterval(),
            config.duration(),
            this::recordSample);
    }

    @Override
    public void run() {
        if (simulation == null || broker == null) {
            throw new IllegalStateException("setup must be called before run");
        }
        simulation.start();
    }

    @Override
    public String name() {
        return ARCHITECTURE;
    }

    private List<Host> createHosts(final int replicas) {
        final var hostList = new ArrayList<Host>(replicas);
        for (var index = 0; index < replicas; index++) {
            hostList.add(HostSimple.of(
                VM_RAM, VM_BW, VM_STORAGE, HOST_CAPACITY));
        }
        return hostList;
    }

    private List<Vm> createVms(final int replicas) {
        final var vmList = new ArrayList<Vm>(replicas);
        for (var index = 0; index < replicas; index++) {
            final var capacity = new CoreCapacity(
                VM_CORES, degradation.coreMips(index, VM_CORE_MIPS));
            final var vm = VmSimple.of(capacity);
            vm.setRam(VM_RAM).setBw(VM_BW).setSize(VM_STORAGE);
            vmList.add(vm);
        }
        return vmList;
    }

    private Vm selectRoundRobinVm(final Cloudlet cloudlet) {
        if (cloudlet.isBoundToVm()) {
            return cloudlet.getVm();
        }
        final var availableVms = workingVms();
        if (availableVms.isEmpty()) {
            return Vm.NULL;
        }
        roundRobinIndex = (roundRobinIndex + 1) % availableVms.size();
        return availableVms.get(roundRobinIndex);
    }

    private Vm selectLeastLoadedVm(final Cloudlet cloudlet) {
        if (cloudlet.isBoundToVm()) {
            return cloudlet.getVm();
        }
        return workingVms().stream()
            .min(Comparator
                .comparingInt((Vm vm) ->
                    vm.getCloudletScheduler().getCloudletList().size())
                .thenComparing(
                    Comparator.comparingDouble(Vm::getTotalMipsCapacity)
                        .reversed()))
            .orElse(Vm.NULL);
    }

    private List<Vm> workingVms() {
        return broker.getVmExecList().stream()
            .filter(Vm::isWorking)
            .toList();
    }

    private void onArrival(final double arrival) {
        final long requestId = nextRequestId++;
        if (!hasAvailableReplica()) {
            failWaitingRequests();
            metricsCollector.recordRequest(
                requestId, name(), arrival, arrival, false);
            return;
        }
        pruneUnavailableReplicas();
        broker.submitCloudlet(createRequestCloudlet(requestId, arrival));
    }

    private boolean hasAvailableReplica() {
        return hosts.stream().anyMatch(host -> !host.isFailed());
    }

    private void pruneUnavailableReplicas() {
        // A VM-creation ack may arrive after its host has already failed.
        broker.getVmExecList().removeIf(
            vm -> vm.isFailed() || vm.getHost().isFailed());
    }

    /**
     * Fails requests still waiting at the broker for a VM when no replica is
     * available, so they are recorded once and never run after a recovery.
     */
    private void failWaitingRequests() {
        for (final var cloudlet
            : List.copyOf(broker.getCloudletWaitingList())) {
            broker.getCloudletWaitingList().remove(cloudlet);
            final var failed = (CloudletAbstract) cloudlet;
            failed.setStatus(Cloudlet.Status.FAILED);
            failed.setFinishTime(simulation.clock());
        }
    }

    private Cloudlet createRequestCloudlet(
        final long requestId,
        final double arrival) {
        final var cloudlet = createCloudlet(shopConfig.criticalRequestLength());
        cloudlet.listeners().addOnFinish(
            info -> recordCompletion(
                requestId, arrival, info.getCloudlet()));
        return cloudlet;
    }

    private Cloudlet createCloudlet(final long length) {
        final var cloudlet = CloudletSimple.of(
            length, CLOUDLET_CORES, new UtilizationModelDynamic(CPU_UTILIZATION));
        cloudlet.setUtilizationModelRam(
            new UtilizationModelDynamic(RESOURCE_UTILIZATION));
        cloudlet.setUtilizationModelBw(
            new UtilizationModelDynamic(RESOURCE_UTILIZATION));
        cloudlet.setSizes(CLOUDLET_SIZE);
        return cloudlet;
    }

    private void dispatchNotification() {
        if (!hasAvailableReplica()) {
            return;
        }
        pruneUnavailableReplicas();
        broker.submitCloudlet(createCloudlet(shopConfig.notificationLength()));
    }

    private void onHostDown(final Host host) {
        for (final var vm : host.getVmList()) {
            broker.getVmExecList().remove(vm);
            vm.setFailed(true);
            for (final var cloudlet
                : vm.getCloudletScheduler().getCloudletList()) {
                vm.getCloudletScheduler().cloudletFail(cloudlet);
            }
        }
        if (!hasAvailableReplica()) {
            failWaitingRequests();
        }
    }

    private void onHostUp(final Host host) {
        for (final var vm : host.getVmList()) {
            vm.setFailed(false);
            if (!broker.getVmExecList().contains(vm)) {
                broker.getVmExecList().add(vm);
            }
        }
    }

    /**
     * Records the state of the replica group at the sample time: the number of
     * created VMs whose host is up and their average CPU utilization.
     */
    private void recordSample(final double time) {
        final var upVms = vms.stream()
            .filter(vm -> vm.isCreated() && vm.isWorking())
            .toList();
        final double cpuUtilization = upVms.isEmpty()
            ? 0.0
            : Math.clamp(
                upVms.stream()
                    .mapToDouble(Vm::getCpuPercentUtilization)
                    .average()
                    .orElse(0.0),
                0.0,
                1.0);
        metricsCollector.recordSample(
            time, name(), upVms.size(), cpuUtilization);
    }

    private void recordCompletion(
        final long requestId,
        final double arrivalTime,
        final Cloudlet cloudlet) {
        // CloudSim invokes onFinish before setting the final SUCCESS status.
        final var success =
            cloudlet.isFinished() && !cloudlet.getStatus().isStopped();
        metricsCollector.recordRequest(
            requestId,
            name(),
            arrivalTime,
            cloudlet.getFinishTime(),
            success);
        if (success) {
            dispatchNotification();
        }
    }
}
