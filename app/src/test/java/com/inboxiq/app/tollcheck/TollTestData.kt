package com.inboxiq.app.tollcheck

/** Loads the signed-list prototype and the labelled set from src/test/resources/tollcheck. */
object TollTestData {
    data class Row(
        val id: String, val split: String, val label: String, val operator: String, val sender: String,
        val text: String, val provenance: String, val fidelity: String, val source: String, val techniques: List<String>,
    ) {
        val isScam: Boolean get() = label == "SCAM"
    }

    private fun resource(path: String): String =
        TollTestData::class.java.classLoader!!.getResourceAsStream(path)!!.bufferedReader(Charsets.UTF_8).readText()

    fun signedList(): SignedList = SignedList.parse(resource("tollcheck/toll_operators.json"))

    /** The generated set (split dev/heldout) plus the hand-written challenge set (split "challenge"). */
    fun rows(): List<Row> = parse("tollcheck/labelled_set.tsv") + parse("tollcheck/challenge_set.tsv")

    private fun parse(path: String): List<Row> =
        resource(path).lines().drop(1).filter { it.isNotBlank() }.map { line ->
            val f = line.split('\t')
            require(f.size == 10) { "Bad row (${f.size} fields): $line" }
            Row(f[0], f[1], f[2], f[3], f[4], f[5].replace("\\n", "\n"), f[6], f[7], f[8], f[9].split(',').filter { it.isNotEmpty() })
        }
}
