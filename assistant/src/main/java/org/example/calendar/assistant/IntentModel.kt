package org.example.calendar.assistant

import ai.onnxruntime.*
import android.content.Context
import java.io.File
import kotlin.math.sqrt

/** MiniLM classifies a request against two fixed intents. Calendar facts never enter the model. */
class IntentModel(private val context: Context) {
    fun classify(request: String): Pair<String, Double> {
        val weights = File(context.filesDir,"model_qint8_arm64.onnx")
        check(weights.isFile) { "Install the model with scripts/setup-demo.sh" }
        val vocab = File(context.filesDir,"vocab.txt").readLines().withIndex().associate { it.value to it.index.toLong() }
        val env = OrtEnvironment.getEnvironment()
        OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(2)
            env.createSession(weights.path,options).use { session ->
                val query=embed(env,session,vocab,request)
                val scores=listOf("schedule" to "choose the first available meeting time",
                    "weather" to "check the weather forecast").map { (intent,example) ->
                    val anchor=embed(env,session,vocab,example)
                    intent to query.indices.sumOf { query[it]*anchor[it] }
                }
                return scores.maxBy { it.second }
            }
        }
    }

    private fun embed(env: OrtEnvironment, session: OrtSession, vocab: Map<String,Long>, text: String): DoubleArray {
        val ids = mutableListOf(vocab.getValue("[CLS]"))
        for (word in Regex("[a-z0-9]+|[^\\s\\w]").findAll(text.lowercase()).map { it.value }) {
            var start=0
            val pieces=mutableListOf<Long>()
            while(start<word.length) {
                var end=word.length
                var token:Long?=null
                while(end>start) {
                    token=vocab[(if(start>0) "##" else "")+word.substring(start,end)]
                    if(token!=null) break
                    end--
                }
                if(token==null) { pieces.clear(); pieces.add(vocab.getValue("[UNK]")); break }
                pieces.add(token); start=end
            }
            ids.addAll(pieces)
        }
        val sequence=(ids.take(127)+vocab.getValue("[SEP]")).toLongArray()
        fun tensor(values:LongArray)=OnnxTensor.createTensor(env,arrayOf(values))
        tensor(sequence).use { tokens -> tensor(LongArray(sequence.size){1}).use { mask -> tensor(LongArray(sequence.size)).use { types ->
            session.run(mapOf("input_ids" to tokens,"attention_mask" to mask,"token_type_ids" to types)).use { results ->
                @Suppress("UNCHECKED_CAST")
                val hidden=(results[0].value as Array<Array<FloatArray>>)[0]
                val pooled=DoubleArray(hidden[0].size) { d -> hidden.sumOf { it[d].toDouble() } / hidden.size }
                val norm=sqrt(pooled.sumOf { it*it })
                return DoubleArray(pooled.size) { pooled[it]/norm }
            }
        } } }
    }
}
