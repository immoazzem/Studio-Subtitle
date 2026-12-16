package studio.cleanup.oracle
import java.util.Base64
fun main() = generateSequence(::readLine).forEach { encoded ->
    val text = String(Base64.getDecoder().decode(encoded), Charsets.UTF_8)
    println(ClassicNonlinguisticGate.decide(text))
}

