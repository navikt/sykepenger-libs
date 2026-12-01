package no.nav.sykepenger.libs.recordconsumer

import com.github.navikt.tbd_libs.kafka.Config
import com.github.navikt.tbd_libs.kafka.ConsumerProducerFactory
import com.github.navikt.tbd_libs.kafka.RecordConsumer
import com.github.navikt.tbd_libs.rapids_and_rivers.KafkaRapid
import com.github.navikt.tbd_libs.rapids_and_rivers_api.RapidsConnection
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import no.nav.sykepenger.libs.kafka.test.TestKafka
import org.apache.kafka.clients.consumer.ConsumerConfig
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.apache.kafka.clients.producer.ProducerRecord
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import java.util.Properties
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class RecordConsumerRegistreringTest {
    private companion object {
        private val kafka = TestKafka.start()

        @JvmStatic
        @AfterAll
        fun stoppKafka() = kafka.stop()
    }

    @Test
    fun `konsumenten starter når rapiden er klar, og håndtereren får meldingene`() =
        registreringTest {
            val mottatt = CopyOnWriteArrayList<String>()
            val alleMottatt = CountDownLatch(3)
            rapid.register(
                recordConsumer {
                    mottatt.add(it.value())
                    alleMottatt.countDown()
                },
            )
            startRapid()

            (1..3).forEach { send("$it", "melding $it") }

            assertTrue(alleMottatt.await(20, SECONDS))
            assertEquals(listOf("melding 1", "melding 2", "melding 3"), mottatt)
        }

    @Test
    fun `rapiden stopper når håndtereren kaster en feil`() =
        registreringTest {
            rapid.register(recordConsumer { error("håndtereren feilet") })
            startRapid()

            send("1", "melding 1")

            venterPåAtRapidenHarStoppet()
            assertFalse(rapid.isRunning())
        }

    @Test
    fun `meldingen som er i gang blir ferdig før onShutdownComplete, også når lytteren er registrert før konsumenten`() =
        registreringTest {
            val meldingStartet = CountDownLatch(1)
            val fortsettMelding = CountDownLatch(1)
            val hendelser = CopyOnWriteArrayList<String>()
            rapid.register(
                object : RapidsConnection.StatusListener {
                    override fun onShutdownComplete(rapidsConnection: RapidsConnection) {
                        hendelser.add("onShutdownComplete")
                    }
                },
            )
            rapid.register(
                recordConsumer {
                    meldingStartet.countDown()
                    fortsettMelding.await()
                    hendelser.add("melding ferdig")
                },
            )
            startRapid()

            send("1", "melding 1")
            assertTrue(meldingStartet.await(20, SECONDS))
            rapid.stop()
            fortsettMelding.countDown()

            venterPåAtRapidenHarStoppet()
            assertEquals(listOf("melding ferdig", "onShutdownComplete"), hendelser)
        }

    private class RegistreringTestContext(
        val rapid: KafkaRapid,
        private val topic: String,
        private val factory: ConsumerProducerFactory,
    ) {
        private var rapidTråd: Thread? = null

        fun recordConsumer(håndterer: (ConsumerRecord<String, String>) -> Unit): RecordConsumer<String, String> =
            factory.createRecordConsumer(
                "record-consumer-${UUID.randomUUID()}",
                listOf(topic),
                Properties().apply { put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest") },
                håndterer,
            )

        fun send(
            key: String,
            value: String,
        ) {
            factory.createProducer(withShutdownHook = false).use { it.send(ProducerRecord(topic, key, value)).get() }
        }

        fun startRapid() {
            rapidTråd = thread { rapid.start() }
        }

        fun venterPåAtRapidenHarStoppet() {
            val tråd = checkNotNull(rapidTråd) { "Rapiden er ikke startet" }
            tråd.join(SECONDS.toMillis(20))
            assertFalse(tråd.isAlive, "Rapiden stoppet ikke")
        }
    }

    private fun registreringTest(block: RegistreringTestContext.() -> Unit) {
        val rapidTopic = "rapid-${UUID.randomUUID()}"
        val topic = "topic-${UUID.randomUUID()}"
        kafka.opprettTopics(rapidTopic, topic)
        val factory = ConsumerProducerFactory(TestKafkaConfig(kafka.connectionProperties()))
        val rapid = KafkaRapid(factory, "kafkarapid-${UUID.randomUUID()}", rapidTopic, SimpleMeterRegistry())
        val context = RegistreringTestContext(rapid, topic, factory)
        try {
            context.block()
        } finally {
            rapid.stop()
            context.venterPåAtRapidenHarStoppet()
        }
    }

    private class TestKafkaConfig(
        private val connectionProperties: Properties,
    ) : Config {
        override fun producerConfig(properties: Properties) =
            Properties().apply {
                putAll(connectionProperties)
                putAll(properties)
            }

        override fun consumerConfig(
            groupId: String,
            properties: Properties,
        ) = Properties().apply {
            putAll(connectionProperties)
            putAll(properties)
            put(ConsumerConfig.GROUP_ID_CONFIG, groupId)
        }

        override fun adminConfig(properties: Properties) =
            Properties().apply {
                putAll(connectionProperties)
                putAll(properties)
            }
    }
}
