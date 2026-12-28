package com.inspection.agent.dto;

import java.util.List;
import java.util.Map;

public class HostSnapshotDto {
    private String hostName;
    private String osInfo;
    private String cpuModel;
    private int logicalCores;
    private int physicalCores;
    private double cpuUsagePercent;
    private double loadAvg1m;
    private double memoryUsedGb;
    private double memoryTotalGb;
    private double memoryUsagePercent;
    private double diskUsedGb;
    private double diskTotalGb;
    private double diskFreeGb;
    private double diskUsagePercent;
    private String uptimeFormatted;
    private long uptimeSeconds;
    private int processCount;
    private String activeIp;
    private double netRxKbps;
    private double netTxKbps;
    private List<Map<String, Object>> topProcesses;
    private String collectedAt;

    public String getHostName() { return hostName; }
    public void setHostName(String hostName) { this.hostName = hostName; }
    public String getOsInfo() { return osInfo; }
    public void setOsInfo(String osInfo) { this.osInfo = osInfo; }
    public String getCpuModel() { return cpuModel; }
    public void setCpuModel(String cpuModel) { this.cpuModel = cpuModel; }
    public int getLogicalCores() { return logicalCores; }
    public void setLogicalCores(int logicalCores) { this.logicalCores = logicalCores; }
    public int getPhysicalCores() { return physicalCores; }
    public void setPhysicalCores(int physicalCores) { this.physicalCores = physicalCores; }
    public double getCpuUsagePercent() { return cpuUsagePercent; }
    public void setCpuUsagePercent(double cpuUsagePercent) { this.cpuUsagePercent = cpuUsagePercent; }
    public double getLoadAvg1m() { return loadAvg1m; }
    public void setLoadAvg1m(double loadAvg1m) { this.loadAvg1m = loadAvg1m; }
    public double getMemoryUsedGb() { return memoryUsedGb; }
    public void setMemoryUsedGb(double memoryUsedGb) { this.memoryUsedGb = memoryUsedGb; }
    public double getMemoryTotalGb() { return memoryTotalGb; }
    public void setMemoryTotalGb(double memoryTotalGb) { this.memoryTotalGb = memoryTotalGb; }
    public double getMemoryUsagePercent() { return memoryUsagePercent; }
    public void setMemoryUsagePercent(double memoryUsagePercent) { this.memoryUsagePercent = memoryUsagePercent; }
    public double getDiskUsedGb() { return diskUsedGb; }
    public void setDiskUsedGb(double diskUsedGb) { this.diskUsedGb = diskUsedGb; }
    public double getDiskTotalGb() { return diskTotalGb; }
    public void setDiskTotalGb(double diskTotalGb) { this.diskTotalGb = diskTotalGb; }
    public double getDiskFreeGb() { return diskFreeGb; }
    public void setDiskFreeGb(double diskFreeGb) { this.diskFreeGb = diskFreeGb; }
    public double getDiskUsagePercent() { return diskUsagePercent; }
    public void setDiskUsagePercent(double diskUsagePercent) { this.diskUsagePercent = diskUsagePercent; }
    public String getUptimeFormatted() { return uptimeFormatted; }
    public void setUptimeFormatted(String uptimeFormatted) { this.uptimeFormatted = uptimeFormatted; }
    public long getUptimeSeconds() { return uptimeSeconds; }
    public void setUptimeSeconds(long uptimeSeconds) { this.uptimeSeconds = uptimeSeconds; }
    public int getProcessCount() { return processCount; }
    public void setProcessCount(int processCount) { this.processCount = processCount; }
    public String getActiveIp() { return activeIp; }
    public void setActiveIp(String activeIp) { this.activeIp = activeIp; }
    public double getNetRxKbps() { return netRxKbps; }
    public void setNetRxKbps(double netRxKbps) { this.netRxKbps = netRxKbps; }
    public double getNetTxKbps() { return netTxKbps; }
    public void setNetTxKbps(double netTxKbps) { this.netTxKbps = netTxKbps; }
    public List<Map<String, Object>> getTopProcesses() { return topProcesses; }
    public void setTopProcesses(List<Map<String, Object>> topProcesses) { this.topProcesses = topProcesses; }
    public String getCollectedAt() { return collectedAt; }
    public void setCollectedAt(String collectedAt) { this.collectedAt = collectedAt; }
}
