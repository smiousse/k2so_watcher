package com.k2so.watcher.service;

import com.k2so.watcher.model.Device;
import com.k2so.watcher.model.DeviceServiceUrl;
import com.k2so.watcher.model.DeviceRole;
import com.k2so.watcher.model.DeviceType;
import com.k2so.watcher.model.LinkType;
import com.k2so.watcher.repository.DeviceRepository;
import com.k2so.watcher.repository.DeviceServiceUrlRepository;
import com.k2so.watcher.repository.ScanResultRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Service
public class DeviceService {

    private final DeviceRepository deviceRepository;
    private final DeviceServiceUrlRepository deviceServiceUrlRepository;
    private final ScanResultRepository scanResultRepository;
    private final AIIdentificationService aiIdentificationService;

    public DeviceService(DeviceRepository deviceRepository,
                        DeviceServiceUrlRepository deviceServiceUrlRepository,
                        ScanResultRepository scanResultRepository,
                        AIIdentificationService aiIdentificationService) {
        this.deviceRepository = deviceRepository;
        this.deviceServiceUrlRepository = deviceServiceUrlRepository;
        this.scanResultRepository = scanResultRepository;
        this.aiIdentificationService = aiIdentificationService;
    }

    public List<Device> getAllDevices() {
        return deviceRepository.findAllOrderByLastSeenDesc();
    }

    public List<Device> getOnlineDevices() {
        return deviceRepository.findByOnlineTrue();
    }

    public List<Device> getUnknownDevices() {
        return deviceRepository.findByKnownFalse();
    }

    public List<Device> getDevicesWithDuplicateIps() {
        return deviceRepository.findDevicesWithDuplicateIpAddresses();
    }

    public Optional<Device> getDeviceById(Long id) {
        return deviceRepository.findById(id);
    }

    public Optional<Device> getDeviceByMac(String macAddress) {
        return deviceRepository.findByMacAddress(macAddress);
    }

    @Transactional
    public Device updateDevice(Long id, String customName, DeviceType deviceType,
                               boolean known, boolean trusted, String notes,
                               String serviceUrl, boolean pinned) {
        Device device = deviceRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Device not found"));

        device.setCustomName(customName);
        device.setDeviceType(deviceType);
        device.setKnown(known);
        device.setTrusted(trusted);
        device.setNotes(notes);
        device.setServiceUrl(serviceUrl);
        device.setPinned(pinned);

        return deviceRepository.save(device);
    }

    @Transactional
    public void markAsKnown(Long id) {
        Device device = deviceRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Device not found"));
        device.setKnown(true);
        deviceRepository.save(device);
    }

    @Transactional
    public void markAsTrusted(Long id) {
        Device device = deviceRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Device not found"));
        device.setTrusted(true);
        device.setKnown(true);
        deviceRepository.save(device);
    }

    @Transactional
    public void deleteDevice(Long id) {
        // children fall back to an inferred parent
        deviceRepository.findByParentId(id).forEach(child -> child.setParentId(null));
        scanResultRepository.deleteByDeviceId(id);
        deviceRepository.deleteById(id);
    }

    /**
     * Sets where a device sits on the network map. Each null means "automatic": the role
     * follows the device type, the parent and link are inferred from the VLAN.
     */
    @Transactional
    public Device updateTopology(Long id, DeviceRole role, Long parentId, LinkType linkType) {
        Device device = deviceRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Device not found"));
        if (parentId != null) {
            DeviceRole effectiveRole = role != null ? role : DeviceRole.defaultFor(device.getDeviceType());
            if (effectiveRole == DeviceRole.ROUTER) {
                throw new IllegalArgumentException("The router is the root of the map: it has no parent");
            }
            if (parentId.equals(id)) {
                throw new IllegalArgumentException("A device cannot be its own parent");
            }
            Device parent = deviceRepository.findById(parentId)
                    .orElseThrow(() -> new IllegalArgumentException("Parent device not found"));
            ensureNoCycle(id, parent);
        }
        device.setRole(role);
        device.setParentId(parentId);
        device.setLinkType(linkType);
        return deviceRepository.save(device);
    }

    private void ensureNoCycle(Long id, Device parent) {
        Set<Long> visited = new HashSet<>();
        Device current = parent;
        while (current != null && current.getParentId() != null && visited.add(current.getId())) {
            if (current.getParentId().equals(id)) {
                throw new IllegalArgumentException("That parent already connects through this device");
            }
            current = deviceRepository.findById(current.getParentId()).orElse(null);
        }
    }

    /**
     * Devices another device can connect through: network gear and servers, network gear
     * first, plus its current parent whatever it is (so saving the form keeps it).
     */
    public List<Device> getParentCandidates(Long id) {
        Long current = deviceRepository.findById(id).map(Device::getParentId).orElse(null);
        return deviceRepository.findAll().stream()
                .filter(d -> !d.getId().equals(id))
                .filter(d -> d.getRole() != DeviceRole.CLIENT || d.getId().equals(current))
                .sorted(Comparator.comparing((Device d) -> d.getRole().ordinal())
                        .thenComparing(Device::getDisplayName, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    @Transactional
    public String identifyWithAI(Long id) {
        Device device = deviceRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Device not found"));

        String identification = aiIdentificationService.identifyDevice(device);
        if (identification != null) {
            device.setAiIdentification(identification);

            // Optionally update device type based on AI suggestion
            DeviceType suggestedType = aiIdentificationService.suggestDeviceType(identification);
            if (suggestedType != DeviceType.UNKNOWN && device.getDeviceType() == DeviceType.UNKNOWN) {
                device.setDeviceType(suggestedType);
            }

            deviceRepository.save(device);
        }

        return identification;
    }

    public long countOnlineDevices() {
        return deviceRepository.countOnlineDevices();
    }

    public long countUnknownDevices() {
        return deviceRepository.countUnknownDevices();
    }

    public long countTotalDevices() {
        return deviceRepository.count();
    }

    public List<Device> getPinnedDevices() {
        return deviceRepository.findByPinnedTrueOrderByCustomNameAsc();
    }

    @Transactional
    public void togglePin(Long id) {
        Device device = deviceRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Device not found"));
        device.setPinned(!device.isPinned());
        deviceRepository.save(device);
    }

    @Transactional
    public void updateServiceUrl(Long id, String serviceUrl) {
        Device device = deviceRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Device not found"));
        device.setServiceUrl(serviceUrl);
        deviceRepository.save(device);
    }

    @Transactional
    public Device saveDevice(Device device) {
        return deviceRepository.save(device);
    }

    // Service URL management methods

    @Transactional
    public DeviceServiceUrl addServiceUrl(Long deviceId, String alias, String url) {
        Device device = deviceRepository.findById(deviceId)
                .orElseThrow(() -> new IllegalArgumentException("Device not found"));

        DeviceServiceUrl serviceUrl = new DeviceServiceUrl(device, alias, url);
        device.addServiceUrl(serviceUrl);
        deviceRepository.save(device);

        return serviceUrl;
    }

    @Transactional
    public void updateServiceUrlEntry(Long serviceUrlId, String alias, String url) {
        DeviceServiceUrl serviceUrl = deviceServiceUrlRepository.findById(serviceUrlId)
                .orElseThrow(() -> new IllegalArgumentException("Service URL not found"));

        serviceUrl.setAlias(alias);
        serviceUrl.setUrl(url);
        deviceServiceUrlRepository.save(serviceUrl);
    }

    @Transactional
    public void deleteServiceUrl(Long serviceUrlId) {
        deviceServiceUrlRepository.deleteById(serviceUrlId);
    }

    public List<DeviceServiceUrl> getServiceUrls(Long deviceId) {
        return deviceServiceUrlRepository.findByDeviceIdOrderByAliasAsc(deviceId);
    }

    public Optional<DeviceServiceUrl> getServiceUrlById(Long serviceUrlId) {
        return deviceServiceUrlRepository.findById(serviceUrlId);
    }
}
