package io.layerport;

import java.util.concurrent.*;
import org.spongepowered.asm.service.*;

/** Mixin blackboard isolated to this launcher's core class loader. */
public final class PropertiesService implements IGlobalPropertyService {
    private static final ConcurrentMap<String,IPropertyKey> keys = new ConcurrentHashMap<>();
    private static final ConcurrentMap<IPropertyKey,Object> values = new ConcurrentHashMap<>();
    private static final class Key implements IPropertyKey {
        final String name;
        Key(String name) { this.name = name; }
        @Override public String toString() { return name; }
    }

    public IPropertyKey resolveKey(String name) { return keys.computeIfAbsent(name, Key::new); }
    @SuppressWarnings("unchecked")
    public <T> T getProperty(IPropertyKey key) { return (T)values.get(key); }
    public void setProperty(IPropertyKey key, Object value) {
        if (value == null) values.remove(key);
        else values.put(key, value);
    }
    public <T> T getProperty(IPropertyKey key, T fallback) {
        T value = getProperty(key);
        return value == null ? fallback : value;
    }
    public String getPropertyString(IPropertyKey key, String fallback) {
        Object value = values.get(key);
        return value == null ? fallback : value.toString();
    }
}
