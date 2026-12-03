import java.io.File
import java.lang.reflect.InvocationTargetException

fun main(args: Array<String>) {
    val root = File(args[0])
    val filter = args.getOrNull(1)
    val loader = Thread.currentThread().contextClassLoader
    var passed = 0; var failed = 0
    root.walkTopDown().filter { it.isFile && it.name.endsWith(".class") && !it.name.contains('$') }.sorted().forEach { f ->
        val name = f.relativeTo(root).path.removeSuffix(".class").replace(File.separatorChar, '.')
        if (filter != null && !name.contains(filter)) return@forEach
        val cls = try { loader.loadClass(name) } catch (e: Throwable) { return@forEach }
        val tests = cls.methods.filter { it.isAnnotationPresent(org.junit.Test::class.java) && !it.isAnnotationPresent(org.junit.Ignore::class.java) }
        if (tests.isEmpty()) return@forEach
        val befores = cls.methods.filter { it.isAnnotationPresent(org.junit.Before::class.java) }
        for (m in tests.sortedBy { it.name }) {
            val inst = cls.getDeclaredConstructor().newInstance()
            try {
                befores.forEach { it.invoke(inst) }
                m.invoke(inst); passed++
            } catch (e: InvocationTargetException) {
                failed++
                println("FAIL ${cls.simpleName}.${m.name}: ${e.targetException}")
                e.targetException.stackTrace.take(6).forEach { println("    at $it") }
            }
        }
    }
    println("Итого: пройдено $passed, упало $failed")
    if (failed > 0) kotlin.system.exitProcess(1)
}
