package org.cloudsimplus.examples.microservices;

import org.cloudsimplus.brokers.DatacenterBroker;
import org.cloudsimplus.brokers.DatacenterBrokerSimple;
import org.cloudsimplus.cloudlets.Cloudlet;
import org.cloudsimplus.cloudlets.CloudletAbstract;
import org.cloudsimplus.cloudlets.CloudletSimple;
import org.cloudsimplus.core.CloudSimPlus;
import org.cloudsimplus.datacenters.DatacenterSimple;
import org.cloudsimplus.examples.common.ArrivalDispatcher;
import org.cloudsimplus.examples.common.DeferredActions;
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
import org.cloudsimplus.placementpolicies.VmPlacementPolicySimple;
import org.cloudsimplus.utilizationmodels.UtilizationModelDynamic;
import org.cloudsimplus.vms.Vm;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Microservices scenario of the online shop.
 *
 * <p>Each service has its own replica group with its own replica count and
 * allocation policy, and every replica runs on a dedicated Host. A critical
 * request is a chain of cloudlets run sequentially by Catalog, Cart, Orders
 * and Payment: the next step is submitted from the {@code onFinish} of the
 * previous one, and the first failed step fails the whole request, which is
 * recorded exactly once. After a successful chain, Notification runs as a
 * separate asynchronous, non-critical cloudlet on its own group; its failure
 * never invalidates the request.</p>
 */
public final class MicroservicesScenario implements Scenario {
    public static final String ARCHITECTURE = "microservices";
    private static final int CLOUDLET_CORES = 1;
    private static final long CLOUDLET_SIZE = 1_024;
    private static final double CPU_UTILIZATION = 0.5;

    /**
     * RAM and bandwidth are kept low so they do not become an unplanned
     * bottleneck; request cost is driven by CPU length.
     */
    private static final double RESOURCE_UTILIZATION = 0.1;

    private final ScenarioConfig config;
    private final WorkloadGenerator workloadGenerator;
    private final MetricsCollector metricsCollector;
    private final FaultConfig faultConfig;
    private final ShopConfig shopConfig;
    private final HopOverhead hopOverhead;
    private final DegradationConfig degradation;
    private CloudSimPlus simulation;
    private DatacenterBroker broker;
    private Map<String, ServiceGroup> groups;
    private Map<Cloudlet, ServiceGroup> cloudletGroups;
    private Map<Host, ServiceGroup> hostGroups;
    private DeferredActions deferredActions;
    private long nextRequestId;

    public MicroservicesScenario(
        final ScenarioConfig config,
        final WorkloadGenerator workloadGenerator,
        final MetricsCollector metricsCollector,
        final FaultConfig faultConfig,
        final ShopConfig shopConfig,
        final HopOverhead hopOverhead) {
        this(config, workloadGenerator, metricsCollector, faultConfig,
            shopConfig, hopOverhead, DegradationConfig.NONE);
    }

    public MicroservicesScenario(
        final ScenarioConfig config,
        final WorkloadGenerator workloadGenerator,
        final MetricsCollector metricsCollector,
        final FaultConfig faultConfig,
        final ShopConfig shopConfig,
        final HopOverhead hopOverhead,
        final DegradationConfig degradation) {
        this.config = Objects.requireNonNull(config, "config");
        this.workloadGenerator = Objects.requireNonNull(
            workloadGenerator, "workloadGenerator");
        this.metricsCollector = Objects.requireNonNull(
            metricsCollector, "metricsCollector");
        this.faultConfig = Objects.requireNonNull(faultConfig, "faultConfig");
        this.shopConfig = Objects.requireNonNull(shopConfig, "shopConfig");
        this.hopOverhead = Objects.requireNonNull(hopOverhead, "hopOverhead");
        this.degradation = Objects.requireNonNull(degradation, "degradation");
        if (!ARCHITECTURE.equals(config.architecture())) {
            throw new IllegalArgumentException(
                "config architecture must be " + ARCHITECTURE);
        }
        requireConfiguredServices(config.replicasPerService());
        for (final var service : ShopConfig.SERVICES) {
            ServiceGroup.normalizePolicy(config.allocationPolicyFor(service));
        }
    }

    @Override
    public void setup() {
        nextRequestId = 0;
        groups = new LinkedHashMap<>();
        cloudletGroups = new IdentityHashMap<>();
        hostGroups = new IdentityHashMap<>();
        simulation = new CloudSimPlus();
        broker = new DatacenterBrokerSimple(simulation);
        // Requests keep arriving after a full outage, so the broker must not
        // shut down while every replica is unavailable.
        broker.setShutdownWhenIdle(false);

        final var hostByVm = new IdentityHashMap<Vm, Host>();
        final var allHosts = new ArrayList<Host>();
        for (final var service : ShopConfig.SERVICES) {
            final var group = new ServiceGroup(
                service,
                config.replicasPerService().get(service),
                config.allocationPolicyFor(service),
                broker,
                degradation);
            groups.put(service, group);
            for (final var host : group.hosts()) {
                hostGroups.put(host, group);
                allHosts.add(host);
            }
            group.vmHosts().forEach(hostByVm::put);
        }
        DatacenterSimple.of(
            simulation,
            allHosts,
            new VmPlacementPolicySimple(
                (policy, vm) -> Optional.ofNullable(hostByVm.get(vm))));
        broker.setVmMapper(this::selectVm);

        new HostFaultInjector(
            simulation,
            groups.values().stream()
                .flatMap(group -> group.faultTargets().stream())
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
            this::recordSamples);
        deferredActions = new DeferredActions(simulation);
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

    private static void requireConfiguredServices(
        final Map<String, Integer> replicasPerService) {
        final var missing = ShopConfig.SERVICES.stream()
            .filter(service -> !replicasPerService.containsKey(service))
            .toList();
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException(
                "replicasPerService must contain every shop service; "
                    + "missing: " + missing);
        }
        final var unknown = replicasPerService.keySet().stream()
            .filter(service -> !ShopConfig.SERVICES.contains(service))
            .sorted()
            .toList();
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException(
                "replicasPerService contains unknown services: " + unknown);
        }
    }

    private Vm selectVm(final Cloudlet cloudlet) {
        final var group = cloudletGroups.get(cloudlet);
        if (group == null) {
            return Vm.NULL;
        }
        return group.selectVm(cloudlet);
    }

    private void onArrival(final double arrival) {
        submitStep(new Request(nextRequestId++, arrival), 0);
    }

    private void submitStep(final Request request, final int stepIndex) {
        final var service = ShopConfig.CRITICAL_SERVICES.get(stepIndex);
        final var group = groups.get(service);
        if (!group.hasAvailableReplica()) {
            failWaitingRequests();
            recordRequest(request, simulation.clock(), false);
            return;
        }
        pruneUnavailableReplicas();
        broker.submitCloudlet(createStepCloudlet(request, stepIndex, group));
    }

    private Cloudlet createStepCloudlet(
        final Request request,
        final int stepIndex,
        final ServiceGroup group) {
        final long baseLength = shopConfig.lengthOf(group.service());
        final var cloudlet = createCloudlet(
            group, hopOverhead.applyLength(baseLength));
        cloudlet.listeners().addOnFinish(
            info -> onStepFinish(request, stepIndex, info.getCloudlet()));
        return cloudlet;
    }

    private Cloudlet createCloudlet(
        final ServiceGroup group,
        final long length) {
        final var cloudlet = CloudletSimple.of(
            length, CLOUDLET_CORES, new UtilizationModelDynamic(CPU_UTILIZATION));
        cloudlet.setUtilizationModelRam(
            new UtilizationModelDynamic(RESOURCE_UTILIZATION));
        cloudlet.setUtilizationModelBw(
            new UtilizationModelDynamic(RESOURCE_UTILIZATION));
        cloudlet.setSizes(CLOUDLET_SIZE);
        cloudletGroups.put(cloudlet, group);
        return cloudlet;
    }

    private void onStepFinish(
        final Request request,
        final int stepIndex,
        final Cloudlet cloudlet) {
        // CloudSim invokes onFinish before setting the final SUCCESS status.
        final var success =
            cloudlet.isFinished() && !cloudlet.getStatus().isStopped();
        if (!success) {
            recordRequest(request, cloudlet.getFinishTime(), false);
            return;
        }
        final int nextStep = stepIndex + 1;
        if (nextStep < ShopConfig.CRITICAL_SERVICES.size()) {
            scheduleAfterHop(() -> submitStep(request, nextStep));
            return;
        }
        recordRequest(request, cloudlet.getFinishTime(), true);
        dispatchNotification();
    }

    private void scheduleAfterHop(final Runnable action) {
        final double delay = hopOverhead.delaySeconds();
        if (delay == 0) {
            action.run();
        } else {
            deferredActions.scheduleAfter(delay, action);
        }
    }

    private void dispatchNotification() {
        final var group = groups.get(ShopConfig.NOTIFICATION);
        if (!group.hasAvailableReplica()) {
            return;
        }
        pruneUnavailableReplicas();
        broker.submitCloudlet(
            createCloudlet(group, shopConfig.notificationLength()));
    }

    private void onHostDown(final Host host) {
        hostGroups.get(host).onHostDown(host);
        failWaitingRequests();
    }

    private void onHostUp(final Host host) {
        hostGroups.get(host).onHostUp(host);
    }

    private void recordRequest(
        final Request request,
        final double finishTime,
        final boolean success) {
        metricsCollector.recordRequest(
            request.id(), name(), request.arrivalTime(), finishTime, success);
    }

    private void recordSamples(final double time) {
        for (final var group : groups.values()) {
            metricsCollector.recordSample(
                time, group.service(), group.vmsUp(), group.cpuUtilization());
        }
    }

    private void pruneUnavailableReplicas() {
        for (final var group : groups.values()) {
            group.pruneUnavailableVms();
        }
    }

    /**
     * Fails cloudlets still waiting at the broker when the service they
     * target has no available replica, so their request is recorded once and
     * never runs after a recovery.
     */
    private void failWaitingRequests() {
        for (final var cloudlet
            : List.copyOf(broker.getCloudletWaitingList())) {
            final var group = cloudletGroups.get(cloudlet);
            if (group == null || group.hasAvailableReplica()) {
                continue;
            }
            broker.getCloudletWaitingList().remove(cloudlet);
            final var failed = (CloudletAbstract) cloudlet;
            failed.setStatus(Cloudlet.Status.FAILED);
            failed.setFinishTime(simulation.clock());
        }
    }

    private record Request(long id, double arrivalTime) {
    }
}
