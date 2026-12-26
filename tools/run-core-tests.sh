#!/usr/bin/env bash
# Runs core/ unit tests WITHOUT Gradle plugin downloads, using the Kotlin compiler
# bundled with Gradle (useful in sandboxes with no Maven access). Needs gradle on PATH.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
L="$(dirname "$(dirname "$(readlink -f "$(which gradle)")")")/lib"
OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
mkdir -p "$OUT/shim"
cat > "$OUT/shim/Shim.kt" <<'K'
package kotlin.test
@Target(AnnotationTarget.FUNCTION) @Retention(AnnotationRetention.RUNTIME) annotation class Test
fun <T> assertEquals(e: T, a: T, m: String? = null) { if (e != a) throw AssertionError("expected <$e> but was <$a> ${m ?: ""}") }
fun assertTrue(a: Boolean, m: String? = null) { if (!a) throw AssertionError("expected true ${m ?: ""}") }
fun assertFalse(a: Boolean, m: String? = null) { if (a) throw AssertionError("expected false ${m ?: ""}") }
K
cat > "$OUT/shim/Run.kt" <<'K'
fun main() {
    val c = Class.forName("nz.atboard.core.CoreTest"); var fail = 0
    for (m in c.declaredMethods.filter { it.isAnnotationPresent(kotlin.test.Test::class.java) }) {
        try { m.invoke(c.getDeclaredConstructor().newInstance()); println("PASS ${m.name}") }
        catch (e: java.lang.reflect.InvocationTargetException) { fail++; println("FAIL ${m.name}: ${e.cause}") }
    }
    println(if (fail == 0) "ALL PASSED" else "$fail FAILED"); if (fail > 0) System.exit(1)
}
K
V=$(ls "$L"/kotlin-stdlib-*.jar | head -1 | sed 's/.*stdlib-//;s/\.jar//')
CP="$L/kotlin-compiler-embeddable-$V.jar:$L/kotlin-stdlib-$V.jar:$L/kotlin-reflect-$V.jar:$L/kotlin-script-runtime-$V.jar:$L/kotlin-daemon-embeddable-$V.jar:$(ls "$L"/annotations-*.jar | head -1):$(ls "$L"/kotlinx-coroutines-core-jvm-*.jar | head -1):$(ls "$L"/trove4j-*.jar | head -1)"
java -cp "$CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -Xallow-kotlin-package -no-stdlib -no-reflect \
  -cp "$L/kotlin-stdlib-$V.jar" -d "$OUT/classes" \
  "$ROOT"/core/src/main/kotlin/nz/atboard/core/*.kt "$OUT"/shim/*.kt "$ROOT"/core/src/test/kotlin/nz/atboard/core/*.kt
java -cp "$OUT/classes:$L/kotlin-stdlib-$V.jar" RunKt
