package com.inspection.agent.skill;

import com.inspection.agent.dto.HostSnapshotDto;
import org.springframework.stereotype.Service;
import oshi.SystemInfo;
import oshi.hardware.CentralProcessor;
import oshi.hardware.GlobalMemory;
import oshi.hardware.HardwareAbstractionLayer;
import oshi.hardware.NetworkIF;
import oshi.hardware.VirtualMemory;
import oshi.software.os.FileSystem;
import oshi.software.os.OSFileStore;
import oshi.software.os.OSProcess;
import oshi.software.os.OperatingSystem;

import java.net.InetAddress;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Service
public class HostMetricsCollector {

    private final SystemInfo systemInfo = new SystemInfo();

    public Map<String, Object> collectCpuMetrics() {
        HardwareAbstractionLayer hal = systemInfo.getHardware();
        CentralProcessor processor = hal.getProcessor();
        long[] prevTicks = processor.getSystemCpuLoadTicks();
        sleepQuietly(350);
        double cpuLoad = processor.getSystemCpuLoadBetweenTicks(prevTicks) * 100.0;
        if (Double.isNaN(cpuLoad) || cpuLoad < 0) {
            cpuLoad = 0.0;
        }
        double[] loadAvg = processor.getSystemLoadAverage(3);
        int logicalCores = processor.getLogicalProcessorCount();
        int physicalCores = processor.getPhysicalProcessorCount();

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("cpuModel", processor.getProcessorIdentifier().getName().trim());
        data.put("cpuUsagePercent", round1(cpuLoad));
        data.put("physicalCores", physicalCores);
        data.put("logicalCores", logicalCores);
        data.put("loadAvg1m", loadAvg[0] >= 0 ? round2(loadAvg[0]) : 0.0);
        data.put("loadAvg5m", loadAvg[1] >= 0 ? round2(loadAvg[1]) : 0.0);
        data.put("loadAvg15m", loadAvg[2] >= 0 ? round2(loadAvg[2]) : 0.0);
        return data;
    }

    public Map<String, Object> collectMemoryMetrics() {
        GlobalMemory memory = systemInfo.getHardware().getMemory();
        long total = memory.getTotal();
        long available = memory.getAvailable();
        long used = Math.max(0, total - available);
        double usagePct = total > 0 ? (used * 100.0 / total) : 0.0;

        VirtualMemory vm = memory.getVirtualMemory();
        long swapTotal = vm.getSwapTotal();
        long swapUsed = vm.getSwapUsed();
        double swapPct = swapTotal > 0 ? (swapUsed * 100.0 / swapTotal) : 0.0;

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("totalGb", round2(bytesToGb(total)));
        data.put("usedGb", round2(bytesToGb(used)));
        data.put("availableGb", round2(bytesToGb(available)));
        data.put("usagePercent", round1(usagePct));
        data.put("swapTotalGb", round2(bytesToGb(swapTotal)));
        data.put("swapUsedGb", round2(bytesToGb(swapUsed)));
        data.put("swapUsagePercent", round1(swapPct));
        return data;
    }

    public Map<String, Object> collectDiskMetrics() {
        OperatingSystem os = systemInfo.getOperatingSystem();
        FileSystem fs = os.getFileSystem();
        List<OSFileStore> stores = fs.getFileStores();

        List<Map<String, Object>> volumes = new ArrayList<>();
        Set<String> seenMounts = new HashSet<>();
        OSFileStore primaryStore = null;

        for (OSFileStore store : stores) {
            String mount = store.getMount();
            long total = store.getTotalSpace();
            if (total <= 0 || mount == null || !seenMounts.add(mount)) {
                continue;
            }
            // Skip macOS virtual/system read-only snapshot mounts for cleaner human reading
            if (mount.startsWith("/System/Volumes/") && !mount.equals("/System/Volumes/Data")) {
                continue;
            }
            if (mount.startsWith("/dev") || mount.startsWith("/private/var/vm")) {
                continue;
            }
            long usable = store.getUsableSpace();
            long used = Math.max(0, total - usable);
            double pct = used * 100.0 / total;

            Map<String, Object> vol = new LinkedHashMap<>();
            vol.put("name", store.getName());
            vol.put("mount", mount);
            vol.put("type", store.getType());
            vol.put("totalGb", round1(bytesToGb(total)));
            vol.put("usedGb", round1(bytesToGb(used)));
            vol.put("freeGb", round1(bytesToGb(usable)));
            vol.put("usagePercent", round1(pct));
            volumes.add(vol);

            if ("/".equals(mount) || "/System/Volumes/Data".equals(mount)) {
                if (primaryStore == null || "/System/Volumes/Data".equals(mount)) {
                    primaryStore = store;
                }
            }
        }

        if (primaryStore == null && !stores.isEmpty()) {
            primaryStore = stores.stream()
                    .filter(s -> s.getTotalSpace() > 0)
                    .max(Comparator.comparingLong(OSFileStore::getTotalSpace))
                    .orElse(stores.get(0));
        }

        double primaryTotalGb = primaryStore != null ? round1(bytesToGb(primaryStore.getTotalSpace())) : 0.0;
        double primaryFreeGb = primaryStore != null ? round1(bytesToGb(primaryStore.getUsableSpace())) : 0.0;
        double primaryUsedGb = round1(Math.max(0, primaryTotalGb - primaryFreeGb));
        double primaryPct = primaryTotalGb > 0 ? round1(primaryUsedGb * 100.0 / primaryTotalGb) : 0.0;

        // Deduplicate macOS / and /System/Volumes/Data if they report identical APFS container capacity
        if (volumes.size() > 1) {
            boolean hasData = volumes.stream().anyMatch(v -> "/System/Volumes/Data".equals(v.get("mount")));
            if (hasData) {
                volumes.removeIf(v -> "/".equals(v.get("mount")));
            }
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("primaryMount", primaryStore != null ? primaryStore.getMount() : "/");
        data.put("totalGb", primaryTotalGb);
        data.put("usedGb", primaryUsedGb);
        data.put("freeGb", primaryFreeGb);
        data.put("usagePercent", primaryPct);
        data.put("volumes", volumes);
        return data;
    }

    public Map<String, Object> collectTopProcesses(int topN) {
        int limit = Math.max(3, Math.min(topN, 15));
        OperatingSystem os = systemInfo.getOperatingSystem();
        GlobalMemory memory = systemInfo.getHardware().getMemory();
        long totalMem = Math.max(1, memory.getTotal());
        int logicalCores = Math.max(1, systemInfo.getHardware().getProcessor().getLogicalProcessorCount());

        List<OSProcess> cpuProcs = os.getProcesses(
                OperatingSystem.ProcessFiltering.ALL_PROCESSES,
                OperatingSystem.ProcessSorting.CPU_DESC,
                limit
        );
        List<OSProcess> memProcs = os.getProcesses(
                OperatingSystem.ProcessFiltering.ALL_PROCESSES,
                OperatingSystem.ProcessSorting.RSS_DESC,
                limit
        );

        List<Map<String, Object>> topByCpu = new ArrayList<>();
        for (OSProcess p : cpuProcs) {
            topByCpu.add(toProcessMap(p, totalMem, logicalCores));
        }
        List<Map<String, Object>> topByMem = new ArrayList<>();
        for (OSProcess p : memProcs) {
            topByMem.add(toProcessMap(p, totalMem, logicalCores));
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("totalProcessCount", os.getProcessCount());
        data.put("totalThreadCount", os.getThreadCount());
        data.put("topByCpu", topByCpu);
        data.put("topByMemory", topByMem);
        return data;
    }

    public Map<String, Object> collectNetworkMetrics() {
        List<NetworkIF> nifs = systemInfo.getHardware().getNetworkIFs(false);
        Map<String, Long[]> before = new HashMap<>();
        for (NetworkIF nif : nifs) {
            nif.updateAttributes();
            before.put(nif.getName(), new Long[]{nif.getBytesRecv(), nif.getBytesSent()});
        }
        sleepQuietly(250);

        List<Map<String, Object>> activeInterfaces = new ArrayList<>();
        double totalRxKbps = 0;
        double totalTxKbps = 0;
        long totalErrors = 0;
        String primaryIp = "127.0.0.1";

        for (NetworkIF nif : nifs) {
            nif.updateAttributes();
            String[] ipv4 = nif.getIPv4addr();
            if (ipv4 == null || ipv4.length == 0) {
                continue;
            }
            String ip = ipv4[0];
            if (ip.startsWith("127.") || ip.startsWith("169.254.")) {
                continue;
            }
            Long[] prev = before.getOrDefault(nif.getName(), new Long[]{nif.getBytesRecv(), nif.getBytesSent()});
            double rxKbps = Math.max(0, nif.getBytesRecv() - prev[0]) / 1024.0 / 0.25;
            double txKbps = Math.max(0, nif.getBytesSent() - prev[1]) / 1024.0 / 0.25;
            long errors = nif.getInErrors() + nif.getOutErrors() + nif.getInDrops();

            totalRxKbps += rxKbps;
            totalTxKbps += txKbps;
            totalErrors += errors;
            if ("127.0.0.1".equals(primaryIp)) {
                primaryIp = ip;
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", nif.getName());
            item.put("displayName", nif.getDisplayName());
            item.put("ipv4", ip);
            item.put("rxKbps", round1(rxKbps));
            item.put("txKbps", round1(txKbps));
            item.put("totalRecvMb", round1(nif.getBytesRecv() / 1024.0 / 1024.0));
            item.put("totalSentMb", round1(nif.getBytesSent() / 1024.0 / 1024.0));
            item.put("errorsAndDrops", errors);
            activeInterfaces.add(item);
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("primaryIp", primaryIp);
        data.put("activeInterfaceCount", activeInterfaces.size());
        data.put("totalRxKbps", round1(totalRxKbps));
        data.put("totalTxKbps", round1(totalTxKbps));
        data.put("totalErrorsAndDrops", totalErrors);
        data.put("interfaces", activeInterfaces);
        return data;
    }

    public Map<String, Object> collectSystemOverview() {
        OperatingSystem os = systemInfo.getOperatingSystem();
        CentralProcessor processor = systemInfo.getHardware().getProcessor();
        long uptimeSeconds = os.getSystemUptime();
        String hostName = resolveHostName();

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("hostName", hostName);
        data.put("osInfo", os.toString());
        data.put("cpuModel", processor.getProcessorIdentifier().getName().trim());
        data.put("architecture", System.getProperty("os.arch"));
        data.put("uptimeSeconds", uptimeSeconds);
        data.put("uptimeDays", round1(uptimeSeconds / 86400.0));
        data.put("uptimeFormatted", formatUptime(uptimeSeconds));
        data.put("processCount", os.getProcessCount());
        data.put("threadCount", os.getThreadCount());
        data.put("javaVersion", System.getProperty("java.version"));
        return data;
    }

    public HostSnapshotDto collectDashboardSnapshot() {
        Map<String, Object> cpu = collectCpuMetrics();
        Map<String, Object> mem = collectMemoryMetrics();
        Map<String, Object> disk = collectDiskMetrics();
        Map<String, Object> proc = collectTopProcesses(5);
        Map<String, Object> net = collectNetworkMetrics();
        Map<String, Object> sys = collectSystemOverview();

        HostSnapshotDto dto = new HostSnapshotDto();
        dto.setHostName((String) sys.get("hostName"));
        dto.setOsInfo((String) sys.get("osInfo"));
        dto.setCpuModel((String) cpu.get("cpuModel"));
        dto.setLogicalCores((int) cpu.get("logicalCores"));
        dto.setPhysicalCores((int) cpu.get("physicalCores"));
        dto.setCpuUsagePercent((double) cpu.get("cpuUsagePercent"));
        dto.setLoadAvg1m((double) cpu.get("loadAvg1m"));
        dto.setMemoryUsedGb((double) mem.get("usedGb"));
        dto.setMemoryTotalGb((double) mem.get("totalGb"));
        dto.setMemoryUsagePercent((double) mem.get("usagePercent"));
        dto.setDiskUsedGb((double) disk.get("usedGb"));
        dto.setDiskTotalGb((double) disk.get("totalGb"));
        dto.setDiskFreeGb((double) disk.get("freeGb"));
        dto.setDiskUsagePercent((double) disk.get("usagePercent"));
        dto.setUptimeFormatted((String) sys.get("uptimeFormatted"));
        dto.setUptimeSeconds((long) sys.get("uptimeSeconds"));
        dto.setProcessCount((int) sys.get("processCount"));
        dto.setActiveIp((String) net.get("primaryIp"));
        dto.setNetRxKbps((double) net.get("totalRxKbps"));
        dto.setNetTxKbps((double) net.get("totalTxKbps"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> topMem = (List<Map<String, Object>>) proc.get("topByMemory");
        dto.setTopProcesses(topMem);
        dto.setCollectedAt(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        return dto;
    }

    private Map<String, Object> toProcessMap(OSProcess p, long totalMem, int logicalCores) {
        Map<String, Object> m = new LinkedHashMap<>();
        double memMb = p.getResidentSetSize() / 1024.0 / 1024.0;
        double memPct = p.getResidentSetSize() * 100.0 / totalMem;
        double cpuPct = p.getProcessCpuLoadCumulative() * 100.0 / logicalCores;
        m.put("pid", p.getProcessID());
        m.put("name", p.getName());
        m.put("cpuPercent", round1(Math.min(100.0, Math.max(0.0, cpuPct))));
        m.put("memoryMb", round1(memMb));
        m.put("memoryPercent", round1(memPct));
        m.put("state", p.getState().name());
        return m;
    }

    private String resolveHostName() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return "localhost";
        }
    }

    private String formatUptime(long seconds) {
        long days = seconds / 86400;
        long hours = (seconds % 86400) / 3600;
        long mins = (seconds % 3600) / 60;
        if (days > 0) {
            return days + " 天 " + hours + " 小时 " + mins + " 分钟";
        }
        if (hours > 0) {
            return hours + " 小时 " + mins + " 分钟";
        }
        return mins + " 分钟";
    }

    private double bytesToGb(long bytes) {
        return bytes / 1024.0 / 1024.0 / 1024.0;
    }

    private double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    private double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
