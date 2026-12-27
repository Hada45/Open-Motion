package kotlin.collections

import app.absentmotion.ios.AccessMap

fun <K, V> LinkedHashMap(initialCapacity: Int, loadFactor: Float, accessOrder: Boolean): AccessMap<K, V> = AccessMap(initialCapacity, loadFactor, accessOrder)
