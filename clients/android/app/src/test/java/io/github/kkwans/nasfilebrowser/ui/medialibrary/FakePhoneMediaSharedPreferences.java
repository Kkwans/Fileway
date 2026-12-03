package io.github.kkwans.nasfilebrowser.ui.medialibrary;

import android.content.SharedPreferences;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Models Android's in-memory update even when the disk commit returns false. */
final class FakePhoneMediaSharedPreferences implements SharedPreferences {
    private final Map<String, Object> values = new HashMap<>();
    private final Set<OnSharedPreferenceChangeListener> listeners = new HashSet<>();
    boolean failNextCommit;
    boolean throwOnFollowingCommit;

    @Override public synchronized Map<String, ?> getAll() { return new HashMap<>(values); }
    @Override public synchronized String getString(String key, String def) { Object v = values.get(key); return v == null ? def : (String) v; }
    @SuppressWarnings("unchecked")
    @Override public synchronized Set<String> getStringSet(String key, Set<String> def) { Object v = values.get(key); return v == null ? def : new HashSet<>((Set<String>) v); }
    @Override public synchronized int getInt(String key, int def) { Object v = values.get(key); return v == null ? def : (Integer) v; }
    @Override public synchronized long getLong(String key, long def) { Object v = values.get(key); return v == null ? def : (Long) v; }
    @Override public synchronized float getFloat(String key, float def) { Object v = values.get(key); return v == null ? def : (Float) v; }
    @Override public synchronized boolean getBoolean(String key, boolean def) { Object v = values.get(key); return v == null ? def : (Boolean) v; }
    @Override public synchronized boolean contains(String key) { return values.containsKey(key); }
    @Override public Editor edit() { return new MemoryEditor(); }
    @Override public synchronized void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) { listeners.add(listener); }
    @Override public synchronized void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) { listeners.remove(listener); }

    private final class MemoryEditor implements Editor {
        private final Map<String, Object> changes = new HashMap<>();
        private final Set<String> removals = new HashSet<>();
        private boolean clear;
        private Editor set(String key, Object value) { changes.put(key, value); removals.remove(key); return this; }
        @Override public Editor putString(String key, String value) { return value == null ? remove(key) : set(key, value); }
        @Override public Editor putStringSet(String key, Set<String> value) { return value == null ? remove(key) : set(key, new HashSet<>(value)); }
        @Override public Editor putInt(String key, int value) { return set(key, value); }
        @Override public Editor putLong(String key, long value) { return set(key, value); }
        @Override public Editor putFloat(String key, float value) { return set(key, value); }
        @Override public Editor putBoolean(String key, boolean value) { return set(key, value); }
        @Override public Editor remove(String key) { changes.remove(key); removals.add(key); return this; }
        @Override public Editor clear() { clear = true; return this; }
        @Override public boolean commit() {
            Set<String> changed = new HashSet<>();
            Set<OnSharedPreferenceChangeListener> observers;
            boolean success;
            synchronized (FakePhoneMediaSharedPreferences.this) {
                if (!failNextCommit && throwOnFollowingCommit) {
                    throwOnFollowingCommit = false;
                    throw new IllegalStateException("Simulated restoration failure");
                }
                if (clear) { changed.addAll(values.keySet()); values.clear(); }
                for (String key : removals) { if (values.containsKey(key)) changed.add(key); values.remove(key); }
                for (Map.Entry<String, Object> entry : changes.entrySet()) {
                    if (!entry.getValue().equals(values.get(entry.getKey()))) changed.add(entry.getKey());
                    values.put(entry.getKey(), entry.getValue());
                }
                success = !failNextCommit;
                failNextCommit = false;
                observers = new HashSet<>(listeners);
            }
            for (String key : changed) for (OnSharedPreferenceChangeListener listener : observers) {
                listener.onSharedPreferenceChanged(FakePhoneMediaSharedPreferences.this, key);
            }
            return success;
        }
        @Override public void apply() { commit(); }
    }
}
