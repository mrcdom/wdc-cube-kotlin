package br.com.wdc.store.test.contract

import br.com.wdc.framework.domain.exception.BusinessException
import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.store.domain.StoreTransactions

/**
 * What one sequence of operations produced on one side (in process, or through the REST API): a line per operation,
 * then the final state of the table. Two runs agree when their lines are equal.
 *
 * @param inTransaction runs each operation the way the REST server runs a call: in a transaction of its own. Without
 *   it, a failed write outside a transaction would be compared with one the server rolled back.
 */
internal class ContractRun private constructor(private val inTransaction: Boolean) {

    val lines = ArrayList<String>()

    /** The full failure of each operation that failed, to explain a disagreement; not compared. */
    val failures = ArrayList<String>()

    suspend fun record(operation: String, outcome: suspend () -> String) {
        val line = try {
            val result = if (inTransaction) StoreTransactions.BEAN.get().required { outcome() } else outcome()
            "$operation -> $result"
        } catch (caught: Exception) {
            failures += "$operation: $caught"
            "$operation -> fails: ${kindOf(caught)}"
        }
        lines += line
    }

    companion object {
        fun local() = ContractRun(inTransaction = true)

        fun rest() = ContractRun(inTransaction = false)

        /**
         * The failures the contract names (the domain's exceptions, which the client maps back from the HTTP status)
         * are compared by kind; any other is just an error, since the local side throws the driver's exception and
         * the remote side an HTTP failure.
         */
        private fun kindOf(caught: Exception): String = when {
            // a 400 through REST, whichever subclass the local side threw: the status is what crosses the wire
            caught is InvalidRequestException -> "InvalidRequestException"
            // the plain BusinessException is what the client makes of a status it has no name for (a 500)
            caught::class == BusinessException::class -> "error"
            caught::class.qualifiedName?.startsWith("br.com.wdc.framework.domain") == true -> caught::class.simpleName!!
            else -> "error"
        }

        fun assertAgree(local: ContractRun, rest: ContractRun) {
            // a failure the contract does not name is a failure of the repository, not of the request: a raw driver
            // exception in process, a 500 through REST. Both sides failing that way would still "agree".
            for ((side, run) in listOf("in process" to local, "REST" to rest)) {
                val unnamed = run.lines.indexOfFirst { it.endsWith("-> fails: error") }
                if (unnamed >= 0) {
                    throw AssertionError(
                        "$side, step $unnamed failed with no error of the contract:\n  ${run.lines[unnamed]}" +
                            "\nfailures: ${run.failures}\nsteps so far:\n  " + run.lines.take(unnamed + 1).joinToString("\n  "),
                    )
                }
            }
            val n = maxOf(local.lines.size, rest.lines.size)
            for (i in 0 until n) {
                val l = local.lines.getOrNull(i) ?: "<nothing>"
                val r = rest.lines.getOrNull(i) ?: "<nothing>"
                if (l != r) {
                    throw AssertionError(
                        "in process and REST disagree at step $i:\n  local: $l\n  rest:  $r" +
                            "\nlocal failures: ${local.failures}\nrest failures: ${rest.failures}" +
                            "\nsteps so far:\n  " + local.lines.take(minOf(i + 1, local.lines.size)).joinToString("\n  "),
                    )
                }
            }
        }

        // :: Rendering that shows every character

        fun text(s: String?): String {
            if (s == null) return "null"
            val b = StringBuilder("\"")
            for (c in s) {
                if (c.code in 0x20..0x7e && c != '"' && c != '\\') b.append(c) else b.append("\\u%04x".format(c.code))
            }
            return b.append('"').toString()
        }

        fun bytes(b: ByteArray?): String = when {
            b == null -> "null"
            b.size <= 32 -> "0x" + b.joinToString("") { "%02x".format(it) }
            else -> "${b.size} bytes #${b.contentHashCode().toString(16)}"
        }
    }
}
