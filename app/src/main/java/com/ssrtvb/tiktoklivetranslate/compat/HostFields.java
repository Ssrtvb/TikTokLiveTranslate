package com.ssrtvb.tiktoklivetranslate.compat;

import com.ssrtvb.tiktoklivetranslate.util.Reflect;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/** Cache class structure, never host objects or field values. */
public final class HostFields {
    private static final ConcurrentHashMap<Class<?>, List<Field>> CACHE = new ConcurrentHashMap<>();

    private HostFields() { }

    public static List<Field> instanceFields(Class<?> owner) {
        return CACHE.computeIfAbsent(owner, type -> {
            List<Field> fields = new ArrayList<>();
            for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
                if (c.getName().startsWith("android.")) break;
                for (Field field : Reflect.fields(c)) {
                    if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic() || field.getType().isPrimitive()) continue;
                    try {
                        field.setAccessible(true);
                        fields.add(field);
                    } catch (RuntimeException ignored) { }
                }
            }
            return java.util.Collections.unmodifiableList(fields);
        });
    }

    public static Field typed(Class<?> owner, String preferred, Predicate<Class<?>> type) {
        Field known = Reflect.field(owner, preferred);
        if (known != null && !Modifier.isStatic(known.getModifiers()) && type.test(known.getType())) return known;
        Field match = null;
        for (Field field : instanceFields(owner)) {
            if (!type.test(field.getType())) continue;
            if (match != null) return null;
            match = field;
        }
        return match;
    }

    public static Object read(Field field, Object owner) {
        if (field == null || owner == null) return null;
        try {
            return field.get(owner);
        } catch (IllegalAccessException | RuntimeException ignored) {
            return null;
        }
    }

    /** A recycled row with an existing but changed binding must never fall back to a stale field. */
    public static Field binding(Object owner, String preferred, Object expected) {
        if (owner == null || expected == null) return null;
        Field known = Reflect.field(owner.getClass(), preferred);
        if (known != null) return read(known, owner) == expected ? known : null;
        Field match = null;
        for (Field field : instanceFields(owner.getClass())) {
            if (read(field, owner) != expected) continue;
            if (match != null) return null;
            match = field;
        }
        return match;
    }
}
