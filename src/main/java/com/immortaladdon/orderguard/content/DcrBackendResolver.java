package com.immortaladdon.orderguard.content;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

/** One bounded scan at a lifecycle or explicit management-query boundary; never a tick poller. */
final class DcrBackendResolver {
    enum Status { NOT_RESOLVED, NOT_READY, RESOLVED, UNSUPPORTED }
    interface ClassLookup { Class<?> find(String name) throws ClassNotFoundException; }
    record Resolution(Status status, String owner, String profile, long generation, int attempts,
                      String reason, DcrAccess.Bridge bridge) {
        boolean available() { return status == Status.RESOLVED && bridge != null; }
    }
    private static final List<String> CANDIDATES = List.of("stellaraxis", "taiji", "leiyu", "thunderwalker");
    private final ClassLookup classes;
    private long generation;
    private int attempts;
    private Resolution current = new Resolution(Status.NOT_RESOLVED, "", "dcr-body-category-v1", 0, 0, "not queried", null);

    DcrBackendResolver() {
        this(name -> Class.forName(name, false, DcrBackendResolver.class.getClassLoader()));
    }
    DcrBackendResolver(ClassLookup classes) { this.classes = classes; }
    synchronized Resolution current() { return current; }
    synchronized Resolution resolve() { return current.status() == Status.NOT_RESOLVED ? scan("first access") : current; }
    synchronized Resolution refresh(String reason) { return scan(reason); }
    synchronized void invalidate(String reason) {
        attempts = 0;
        current = new Resolution(Status.NOT_RESOLVED, "", "dcr-body-category-v1", ++generation, 0, reason, null);
    }
    private Resolution scan(String phase) {
        attempts++;
        List<String> unavailable = new ArrayList<>(), incompatible = new ArrayList<>();
        for (String owner : CANDIDATES) {
            String prefix = "com.immortaladdon." + owner + ".dcr.";
            try {
                Class<?> bus = classes.find(prefix + "DcrBus");
                Method leader = bus.getMethod("isLeader");
                if (!Modifier.isStatic(leader.getModifiers()) || leader.getReturnType() != boolean.class)
                    throw new NoSuchMethodException("static boolean isLeader()");
                if (!Boolean.TRUE.equals(leader.invoke(null))) {
                    unavailable.add(owner + ": not elected leader");
                    continue;
                }
                Class<?> type = classes.find(prefix + "DcrProfessionSwitch");
                boolean unchanged = current.available() && current.owner().equals(owner) && current.bridge().type() == type;
                DcrAccess.Bridge backend = unchanged ? current.bridge() : new DcrAccess.Bridge(type);
                if (!unchanged) generation++;
                current = new Resolution(Status.RESOLVED, owner, "dcr-body-category-v1", generation, attempts,
                        phase + ": selected public body/toggle/category contract", backend);
                return current;
            } catch (ClassNotFoundException absent) {
                unavailable.add(owner + ": " + absent.getMessage());
            } catch (InvocationTargetException | LinkageError temporary) {
                unavailable.add(owner + ": leader not ready (" + temporary.getClass().getSimpleName() + ")");
            } catch (ReflectiveOperationException | IllegalArgumentException unsupported) {
                incompatible.add(owner + ": " + unsupported.getMessage());
            }
        }
        Status status = incompatible.isEmpty() ? Status.NOT_READY : Status.UNSUPPORTED;
        String details = String.join("; ", incompatible.isEmpty() ? unavailable : incompatible);
        current = new Resolution(status, "", "dcr-body-category-v1", ++generation, attempts, phase + ": " + details, null);
        return current;
    }
}
