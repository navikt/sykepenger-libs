# sykepenger-libs - record-consumer

`RapidsConnection.register` kjører en `RecordConsumer` fra [tbd-libs kafka](https://github.com/navikt/tbd-libs/blob/main/kafka/README.md) sammen med rapiden, for å lese en topic utenfor rapiden. Rapiden starter konsumenten når den er klar, stopper den når rapiden stopper, og stopper rapiden når konsumenten feiler.

Modulen tar ikke med `RapidsConnection`. Appen må få den fra sin egen rapids-and-rivers, for eksempel `com.github.navikt:rapids-and-rivers`.

Lukk en egen producer i `onShutdownComplete`. Da har alle konsumentene stoppet, uansett hvilken rekkefølge de er registrert i.

```kotlin
val producer = factory.createProducer(withShutdownHook = false)
val recordConsumer = factory.createRecordConsumer("min-consumergruppe", listOf("min_topic"), properties) { record ->
    /* gjør noe med meldingen */
    producer.send(ProducerRecord("annen_topic", record.key(), "svar")).get()
}

rapidsConnection.register(recordConsumer)
rapidsConnection.register(
    object : RapidsConnection.StatusListener {
        override fun onShutdownComplete(rapidsConnection: RapidsConnection) {
            producer.close()
        }
    },
)
```

## Ta i bruk

```kotlin
dependencies {
    implementation("no.nav.sykepenger.libs:record-consumer:<versjon>")
}
```
