package com.k2so.watcher.service;

import com.k2so.watcher.model.Device;
import com.k2so.watcher.model.DeviceType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DeviceIdentificationServiceTest {

    private final DeviceIdentificationService service = new DeviceIdentificationService();

    private DeviceType typeFor(String vendor) {
        Device d = new Device();
        d.setMacAddress("AA:BB:CC:00:00:01");
        d.setVendor(vendor);
        return service.identifyDeviceType(d);
    }

    @Test
    void fullRegisteredVendorNamesStillMapToATypes() {
        assertEquals(DeviceType.SMARTPHONE, typeFor("Apple, Inc."));
        assertEquals(DeviceType.SERVER, typeFor("Raspberry Pi Trading Ltd"));
        assertEquals(DeviceType.ROUTER, typeFor("Cisco Systems, Inc"));
        assertEquals(DeviceType.COMPUTER, typeFor("Dell Inc."));
    }

    @Test
    void shortNamesStillWorkAndCaseDoesNotMatter() {
        assertEquals(DeviceType.SMARTPHONE, typeFor("Apple"));
        assertEquals(DeviceType.GAMING_CONSOLE, typeFor("NINTENDO CO.,LTD"));
    }

    @Test
    void unknownOrUnmatchedVendorGivesUnknown() {
        assertEquals(DeviceType.UNKNOWN, typeFor("Unknown"));
        assertEquals(DeviceType.UNKNOWN, typeFor("Private (randomized MAC)"));
        assertEquals(DeviceType.UNKNOWN, typeFor("Qingdao Intelligent&Precise Electronics Co.,Ltd."));
    }
}
