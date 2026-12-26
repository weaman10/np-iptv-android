package android.util;

/** Stand-in so the pure matching code runs on a plain JVM. */
public class LruCache<K, V> {
    private final java.util.HashMap<K, V> map = new java.util.HashMap<>();
    public LruCache(int max) {}
    public V get(K k) { return map.get(k); }
    public V put(K k, V v) { return map.put(k, v); }
}
