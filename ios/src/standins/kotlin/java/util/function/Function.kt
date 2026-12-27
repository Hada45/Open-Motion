package java.util.function

fun interface IntConsumer {
    fun accept(value: Int)
}

fun interface Consumer<T> {
    fun accept(value: T)
}

fun interface Supplier<T> {
    fun get(): T
}

fun interface BiConsumer<T, U> {
    fun accept(t: T, u: U)
}

@kotlin.native.ObjCName("JavaPredicate") fun interface Predicate<T> {
    fun test(t: T): Boolean
}
