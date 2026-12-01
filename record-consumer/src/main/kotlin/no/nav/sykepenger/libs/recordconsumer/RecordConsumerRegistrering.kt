package no.nav.sykepenger.libs.recordconsumer

import com.github.navikt.tbd_libs.kafka.RecordConsumer
import com.github.navikt.tbd_libs.rapids_and_rivers_api.RapidsConnection
import no.nav.sykepenger.libs.logging.loggError
import no.nav.sykepenger.libs.logging.loggInfo
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Kjører [recordConsumer] i en egen tråd fra første gang rapiden er klar, slik at det appen gjør i `onStartup`, er ferdig først.
 * Konsumenten startes bare én gang, også når rapiden blir klar på nytt etter en rebalansering.
 *
 * Feiler konsumenten, stoppes rapiden. Når rapiden stopper, stoppes konsumenten i `onShutdown`.
 * Lukk en egen producer i `onShutdownComplete`. Da har alle konsumentene stoppet, slik at det håndtererne sender, blir sendt ferdig.
 */
fun RapidsConnection.register(recordConsumer: RecordConsumer<*, *>) {
    register(RecordConsumerListener(recordConsumer))
}

private class RecordConsumerListener(
    private val recordConsumer: RecordConsumer<*, *>,
) : RapidsConnection.StatusListener {
    private val startet = AtomicBoolean(false)
    private val topics = recordConsumer.topics.joinToString()

    @Volatile
    private var tråd: Thread? = null

    override fun onReady(rapidsConnection: RapidsConnection) {
        if (!startet.compareAndSet(false, true)) return
        tråd =
            thread(name = "record-consumer-$topics") {
                loggInfo("Starter konsumering av $topics")
                try {
                    recordConsumer.run()
                    loggInfo("Stoppet konsumering av $topics")
                } catch (err: Throwable) {
                    loggError("Konsumeringen av $topics feilet. Stopper rapiden, slik at poden starter på nytt", err)
                    rapidsConnection.stop()
                }
            }
    }

    override fun onShutdown(rapidsConnection: RapidsConnection) {
        recordConsumer.stop()
        tråd?.join()
    }
}
