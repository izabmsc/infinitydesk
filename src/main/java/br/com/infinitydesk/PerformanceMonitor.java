package br.com.infinitydesk;

import java.lang.management.ManagementFactory;

final class PerformanceMonitor {
    record Sample(double cpu, long memoryTotal, long memoryUsed) { }
    private final com.sun.management.OperatingSystemMXBean os = (com.sun.management.OperatingSystemMXBean)ManagementFactory.getOperatingSystemMXBean();
    Sample read() {
        double cpu = os.getCpuLoad();
        long total = os.getTotalMemorySize(), free = os.getFreeMemorySize();
        return new Sample(cpu, total, total-free);
    }
}
