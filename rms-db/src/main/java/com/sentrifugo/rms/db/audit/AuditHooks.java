package com.sentrifugo.rms.db.audit;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Registry of Spring-side listeners for JPA lifecycle events. Each registered hook is called in
 * registration order; one hook failing never stops the others.
 */
public final class AuditHooks {

    private static final List<AuditHook> HOOKS = new CopyOnWriteArrayList<>();

    private static final AuditHook COMPOSITE = new AuditHook() {
        @Override
        public void onCreate(Object entity, Map<String, Object> after) {
            for (AuditHook h : HOOKS) {
                try {
                    h.onCreate(entity, after);
                } catch (RuntimeException ignored) {
                    // best-effort, must never break the business transaction
                }
            }
        }

        @Override
        public void onUpdate(Object entity, Map<String, Object> before, Map<String, Object> after) {
            for (AuditHook h : HOOKS) {
                try {
                    h.onUpdate(entity, before, after);
                } catch (RuntimeException ignored) {
                    // best-effort, must never break the business transaction
                }
            }
        }

        @Override
        public void onDelete(Object entity, Map<String, Object> before) {
            for (AuditHook h : HOOKS) {
                try {
                    h.onDelete(entity, before);
                } catch (RuntimeException ignored) {
                    // best-effort, must never break the business transaction
                }
            }
        }
    };

    private AuditHooks() {
    }

    public static void register(AuditHook auditHook) {
        if (auditHook != null && !HOOKS.contains(auditHook)) {
            HOOKS.add(auditHook);
        }
    }

    public static AuditHook get() {
        return HOOKS.isEmpty() ? null : COMPOSITE;
    }
}
