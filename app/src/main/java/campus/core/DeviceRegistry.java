package campus.core;

import java.util.Collection;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

@Component
public class DeviceRegistry {

    private final ConcurrentHashMap<String, DeviceState> devices = new ConcurrentHashMap<>();

    public DeviceState getOrCreate(String id, String type, String room) {
        return devices.computeIfAbsent(id, k -> new DeviceState(id, type, room));
    }

    public DeviceState get(String id) {
        return devices.get(id);
    }

    public Collection<DeviceState> all() {
        return devices.values();
    }
}
