package org.cloudsimplus.examples.microservices;

import org.cloudsimplus.brokers.DatacenterBroker;
import org.cloudsimplus.cloudlets.Cloudlet;
import org.cloudsimplus.examples.common.DegradationConfig;
import org.cloudsimplus.examples.common.HostFaultInjector;
import org.cloudsimplus.hosts.Host;
import org.cloudsimplus.hosts.HostSimple;
import org.cloudsimplus.resources.CoreCapacity;
import org.cloudsimplus.vms.Vm;
import org.cloudsimplus.vms.VmSimple;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * VM replicas of one microservice, together with the allocation policy used
 * to pick a replica for a cloudlet.
 *
 * <p>A Host has the capacity of one full VM and every VM requires all of the
 * Host's cores, so each replica runs on its own dedicated Host and host
 * failures are independent even when a replica is degraded. Each VM is paired
 * with its Host from creation, which lets the scenario place every VM on its
 * dedicated Host and tag the Hosts with the service they serve.</p>
 */
public final class ServiceGroup {
    private static final String ROUND_ROBIN_POLICY = "round-robin";
    private static final String LEAST_LOADED_POLICY = "least-loaded";

    private static final int VM_CORES = 2;
    private static final long VM_CORE_MIPS = 1_000;
    private static final long VM_RAM = 4_096;
    private static final long VM_BW = 10_000;
    private static final long VM_STORAGE = 10_000;
    private static final CoreCapacity HOST_CAPACITY =
        new CoreCapacity(VM_CORES, VM_CORE_MIPS);

    private final String service;
    private final List<Host> hosts;
    private final List<Vm> vms;
    private final Map<Vm, Host> vmHosts;
    private final String allocationPolicy;
    private final DatacenterBroker broker;
    private int roundRobinIndex = -1;

    /**
     * Creates the group's hosts and VMs and submits the VMs to the broker.
     *
     * @param service shop service served by this group
     * @param replicas number of VM replicas, one per dedicated host
     * @param allocationPolicy replica selection policy of this group
     * @param broker broker that will execute the group's cloudlets
     */
    public ServiceGroup(
        final String service,
        final int replicas,
        final String allocationPolicy,
        final DatacenterBroker broker) {
        this(service, replicas, allocationPolicy, broker,
            DegradationConfig.NONE);
    }

    /**
     * Creates the group's hosts and VMs and submits the VMs to the broker.
     *
     * @param service shop service served by this group
     * @param replicas number of VM replicas, one per dedicated host
     * @param allocationPolicy replica selection policy of this group
     * @param broker broker that will execute the group's cloudlets
     * @param degradation CPU capacity degradation applied to the replicas
     */
    public ServiceGroup(
        final String service,
        final int replicas,
        final String allocationPolicy,
        final DatacenterBroker broker,
        final DegradationConfig degradation) {
        if (service == null || service.isBlank()) {
            throw new IllegalArgumentException("service must not be blank");
        }
        if (replicas <= 0) {
            throw new IllegalArgumentException("replicas must be positive");
        }
        Objects.requireNonNull(degradation, "degradation");
        this.service = service;
        this.allocationPolicy = normalizePolicy(allocationPolicy);
        this.broker = Objects.requireNonNull(broker, "broker");
        this.hosts = new ArrayList<Host>(replicas);
        this.vms = new ArrayList<Vm>(replicas);
        this.vmHosts = new IdentityHashMap<Vm, Host>();
        for (var index = 0; index < replicas; index++) {
            final var host = HostSimple.of(
                VM_RAM, VM_BW, VM_STORAGE, HOST_CAPACITY);
            final var capacity = new CoreCapacity(
                VM_CORES, degradation.coreMips(index, VM_CORE_MIPS));
            final var vm = VmSimple.of(capacity);
            vm.setRam(VM_RAM).setBw(VM_BW).setSize(VM_STORAGE);
            hosts.add(host);
            vms.add(vm);
            vmHosts.put(vm, host);
        }
        broker.submitVmList(vms);
    }

    /**
     * @param allocationPolicy policy name
     * @return the policy name normalized to lower case
     */
    static String normalizePolicy(final String allocationPolicy) {
        Objects.requireNonNull(allocationPolicy, "allocationPolicy");
        final var policy = allocationPolicy.toLowerCase(Locale.ROOT);
        if (!ROUND_ROBIN_POLICY.equals(policy)
            && !LEAST_LOADED_POLICY.equals(policy)) {
            throw new IllegalArgumentException(
                "allocationPolicy must be " + ROUND_ROBIN_POLICY
                    + " or " + LEAST_LOADED_POLICY);
        }
        return policy;
    }

    /**
     * @return the shop service served by this group
     */
    public String service() {
        return service;
    }

    /**
     * @return the hosts of the replicas, in replica order
     */
    public List<Host> hosts() {
        return List.copyOf(hosts);
    }

    /**
     * @return each replica's VM mapped to its dedicated host; the map is
     * keyed by VM identity because VM equality depends on mutable fields
     */
    public Map<Vm, Host> vmHosts() {
        return Collections.unmodifiableMap(vmHosts);
    }

    /**
     * @return one fault injector target per replica host, bound to this service
     */
    public List<HostFaultInjector.Target> faultTargets() {
        return hosts.stream()
            .map(host -> new HostFaultInjector.Target(host, service))
            .toList();
    }

    /**
     * @return true if at least one replica's host is up
     */
    public boolean hasAvailableReplica() {
        return hosts.stream().anyMatch(host -> !host.isFailed());
    }

    /**
     * Selects a working replica VM for a cloudlet according to this group's
     * allocation policy.
     *
     * @param cloudlet cloudlet to place
     * @return the selected VM, or {@code Vm.NULL} when no replica is available
     */
    Vm selectVm(final Cloudlet cloudlet) {
        if (cloudlet.isBoundToVm()) {
            return cloudlet.getVm();
        }
        final var available = broker.getVmExecList().stream()
            .filter(vmHosts::containsKey)
            .filter(Vm::isWorking)
            .toList();
        if (available.isEmpty()) {
            return Vm.NULL;
        }
        if (LEAST_LOADED_POLICY.equals(allocationPolicy)) {
            return available.stream()
                .min(Comparator
                    .comparingInt((Vm vm) ->
                        vm.getCloudletScheduler().getCloudletList().size())
                    .thenComparing(
                        Comparator.comparingDouble(Vm::getTotalMipsCapacity)
                            .reversed()))
                .orElse(Vm.NULL);
        }
        roundRobinIndex = (roundRobinIndex + 1) % available.size();
        return available.get(roundRobinIndex);
    }

    /**
     * Takes the replicas of a failed host out of service and fails the
     * cloudlets they are running or holding.
     *
     * @param host host that just failed
     */
    void onHostDown(final Host host) {
        for (final var vm : host.getVmList()) {
            broker.getVmExecList().remove(vm);
            vm.setFailed(true);
            for (final var cloudlet
                : vm.getCloudletScheduler().getCloudletList()) {
                vm.getCloudletScheduler().cloudletFail(cloudlet);
            }
        }
    }

    /**
     * Restores the replicas of a recovered host to the broker.
     *
     * @param host host that just recovered
     */
    void onHostUp(final Host host) {
        for (final var vm : host.getVmList()) {
            vm.setFailed(false);
            if (!broker.getVmExecList().contains(vm)) {
                broker.getVmExecList().add(vm);
            }
        }
    }

    /**
     * Removes failed replicas of this group from the broker's executable list.
     */
    void pruneUnavailableVms() {
        broker.getVmExecList().removeIf(
            vm -> vmHosts.containsKey(vm)
                && (vm.isFailed() || vm.getHost().isFailed()));
    }

    /**
     * @return the number of replicas that are created and not failed
     */
    int vmsUp() {
        return (int) vms.stream()
            .filter(ServiceGroup::isUp)
            .count();
    }

    /**
     * @return average CPU utilization of the replicas that are up, in [0, 1],
     * or 0 when no replica is up
     */
    double cpuUtilization() {
        final var upVms = vms.stream()
            .filter(ServiceGroup::isUp)
            .toList();
        if (upVms.isEmpty()) {
            return 0.0;
        }
        return Math.clamp(
            upVms.stream()
                .mapToDouble(Vm::getCpuPercentUtilization)
                .average()
                .orElse(0.0),
            0.0,
            1.0);
    }

    private static boolean isUp(final Vm vm) {
        return vm.isCreated() && vm.isWorking();
    }
}
