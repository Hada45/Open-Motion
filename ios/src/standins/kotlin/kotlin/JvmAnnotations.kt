package kotlin

import kotlin.reflect.KClass
import kotlinx.coroutines.IO as nativeIo

typealias Volatile = kotlin.concurrent.Volatile
@Retention(AnnotationRetention.SOURCE)
annotation class JvmStatic

@Retention(AnnotationRetention.SOURCE)
annotation class JvmField

@Retention(AnnotationRetention.SOURCE)
annotation class JvmOverloads

@Retention(AnnotationRetention.SOURCE)
annotation class JvmName(val name: String)

@Retention(AnnotationRetention.SOURCE)
annotation class JvmInline

@Target(AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY_GETTER, AnnotationTarget.PROPERTY_SETTER)
@Retention(AnnotationRetention.SOURCE)
annotation class Synchronized

@Target(AnnotationTarget.FUNCTION, AnnotationTarget.CONSTRUCTOR, AnnotationTarget.PROPERTY_GETTER, AnnotationTarget.PROPERTY_SETTER, AnnotationTarget.CLASS)
@Retention(AnnotationRetention.SOURCE)
annotation class Throws(vararg val exceptionClasses: KClass<out Throwable>)

class JavaClass<T : Any>(val kotlin: KClass<T>) {
    val simpleName: String get() = kotlin.simpleName ?: ""
    val name: String get() = kotlin.qualifiedName ?: simpleName
    fun isInstance(value: Any?): Boolean = kotlin.isInstance(value)
    override fun equals(other: Any?): Boolean = other is JavaClass<*> && other.kotlin == kotlin
    override fun hashCode(): Int = kotlin.hashCode()
    override fun toString(): String = "class $name"
}

val <T : Any> T.javaClass: JavaClass<T>
    @Suppress("UNCHECKED_CAST") get() = JavaClass(this::class as KClass<T>)

val kotlinx.coroutines.Dispatchers.IO: kotlinx.coroutines.CoroutineDispatcher
    get() = kotlinx.coroutines.Dispatchers.nativeIo

typealias Class<T> = JavaClass<T>

val <T : Any> KClass<T>.java: JavaClass<T> get() = JavaClass(this)
