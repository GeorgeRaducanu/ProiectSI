package org.cloudsimplus.examples.monolith;

import org.cloudsimplus.brokers.DatacenterBroker;
import org.cloudsimplus.brokers.DatacenterBrokerSimple;
import org.cloudsimplus.cloudlets.Cloudlet;
import org.cloudsimplus.cloudlets.CloudletSimple;
import org.cloudsimplus.core.CloudSimPlus;
import org.cloudsimplus.datacenters.Datacenter;
import org.cloudsimplus.datacenters.DatacenterSimple;
import org.cloudsimplus.examples.common.MetricsCollector;
import org.cloudsimplus.examples.common.Scenario;
import org.cloudsimplus.examples.common.ScenarioConfig;
import org.cloudsimplus.examples.common.WorkloadGenerator;
import org.cloudsimplus.hosts.Host;
import org.cloudsimplus.hosts.HostSimple;
import org.cloudsimplus.resources.CoreCapacity;
import org.cloudsimplus.utilizationmodels.UtilizationModelDynamic;
import org.cloudsimplus.vms.Vm;
import org.cloudsimplus.vms.VmSimple;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Minimal monolithic scenario used as the first executable simulation slice.
 */
public final class MonolithScenario implements Scenario {
    private static final String ARCHITECTURE = "monolith";
    private static final String SERVICE = "monolith";
    private static final long REQUEST_LENGTH = 1_000;
    private static final int REQUEST_CORES = 1;
    private static final int HOST_RAM = 4_096;
    private static final long HOST_BW = 10_000;
    private static final long HOST_STORAGE = 1_000_000;
    private static final CoreCapacity HOST_CAPACITY = new CoreCapacity(8, 1_000);
    private static final CoreCapacity VM_CAPACITY = new CoreCapacity(2, 1_000);

    private final ScenarioConfig config;
    private final WorkloadGenerator workloadGenerator;
    private final MetricsCollector metricsCollector;
    private final List<Cloudlet> completedCloudlets = new ArrayList<>();
    private CloudSimPlus simulation;
    private DatacenterBroker broker;

    public MonolithScenario(
        final ScenarioConfig config,
        final WorkloadGenerator workloadGenerator,
        final MetricsCollector metricsCollector) {
        this.config = Objects.requireNonNull(config, "config");
        this.workloadGenerator = Objects.requireNonNull(
            workloadGenerator, "workloadGenerator");
        this.metricsCollector = Objects.requireNonNull(
            metricsCollector, "metricsCollector");
        if (!ARCHITECTURE.equals(config.architecture())) {
            throw new IllegalArgumentException(
                "config architecture must be " + ARCHITECTURE);
        }
    }

    @Override
    public void setup() {
        simulation = new CloudSimPlus();
        createDatacenter();
        broker = new DatacenterBrokerSimple(simulation);

        final var vms = createVms();
        final var cloudlets = createCloudlets();
        broker.submitVmList(vms);
        broker.submitCloudletList(cloudlets);
    }

    @Override
    public void run() {
        if (simulation == null || broker == null) {
            throw new IllegalStateException("setup must be called before run");
        }
        simulation.start();
        completedCloudlets.forEach(this::recordCompletion);
    }

    @Override
    public String name() {
        return ARCHITECTURE;
    }

    private void createDatacenter() {
        final var hosts = List.<Host>of(
            HostSimple.of(HOST_RAM, HOST_BW, HOST_STORAGE, HOST_CAPACITY));
        DatacenterSimple.of(simulation, hosts);
    }

    private List<Vm> createVms() {
        final var replicas = config.replicasPerService()
            .getOrDefault(SERVICE, 1);
        final var vms = new ArrayList<Vm>(replicas);
        for (var index = 0; index < replicas; index++) {
            final var vm = VmSimple.of(VM_CAPACITY);
            vm.setRam(1_024).setBw(1_000).setSize(10_000);
            vms.add(vm);
        }
        return vms;
    }

    private List<Cloudlet> createCloudlets() {
        final var arrivals = workloadGenerator.generate(config);
        final var cloudlets = new ArrayList<Cloudlet>(arrivals.size());
        final var utilization = new UtilizationModelDynamic(0.5);
        for (final var arrival : arrivals) {
            final var cloudlet = CloudletSimple.of(
                REQUEST_LENGTH, REQUEST_CORES, utilization);
            cloudlet.setSizes(1_024);
            cloudlet.setSubmissionDelay(arrival);
            cloudlet.listeners().addOnFinish(
                info -> completedCloudlets.add(info.getCloudlet()));
            cloudlets.add(cloudlet);
        }
        return cloudlets;
    }

    private void recordCompletion(final Cloudlet cloudlet) {
        final var arrivalTime = cloudlet.getSubmissionDelay();
        final var finishTime = cloudlet.getFinishTime();
        metricsCollector.recordRequest(
            cloudlet.getId(),
            name(),
            arrivalTime,
            finishTime,
            cloudlet.getStatus() == Cloudlet.Status.SUCCESS);
    }
}
