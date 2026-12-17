package fi.oph.kouta.logging.json

import org.apache.logging.log4j.Level
import org.apache.logging.log4j.core.impl.Log4jLogEvent
import org.apache.logging.log4j.message.SimpleMessage
import org.apache.logging.log4j.util.SortedArrayStringMap
import org.json4s._
import org.json4s.jackson.JsonMethods
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers

import java.nio.charset.StandardCharsets
import java.time.Instant

class KoutaJsonLayoutSpec extends AnyFlatSpec with Matchers {

  private val layout = new KoutaJsonLayout()

  private def event(
      level: Level,
      message: String,
      thrown: Throwable = null,
      context: Map[String, String] = Map.empty
  ): Log4jLogEvent = {
    val contextData = new SortedArrayStringMap()
    context.foreach { case (key, value) => contextData.putValue(key, value) }
    Log4jLogEvent
      .newBuilder()
      .setLoggerName("fi.oph.kouta.service.KoulutusService")
      .setLevel(level)
      .setThreadName("qtp1234-56")
      .setMessage(new SimpleMessage(message))
      .setThrown(thrown)
      .setContextData(contextData)
      .setTimeMillis(Instant.parse("2026-12-16T10:15:30.123Z").toEpochMilli)
      .build()
  }

  /** Jäsentää yhden lokirivin. Kaatuu, jos rivi ei ole yksi JSON-olio yhdellä rivillä. */
  private def parse(line: String): JObject = {
    line should endWith("\n")
    line.stripSuffix("\n") should not include "\n"
    JsonMethods.parse(line).asInstanceOf[JObject]
  }

  private def field(json: JObject, name: String): String = (json \ name) match {
    case JString(value) => value
    case other          => fail(s"Kenttä $name ei ole merkkijono: $other")
  }

  private def stackTrace(json: JObject): List[String] = (json \ "stack_trace") match {
    case JArray(lines) => lines.collect { case JString(line) => line }
    case other         => fail(s"Kenttä stack_trace ei ole taulukko: $other")
  }

  /** Luo poikkeuksen annetun syvyisen kutsupinon pohjalla. Rekursio ei saa olla häntärekursio, jotta kääntäjä ei
    * muuta sitä silmukaksi ja kutsupino jää matalaksi.
    */
  private def syva(syvyys: Int)(f: => Throwable): Throwable =
    if (syvyys == 0) f
    else {
      val thrown = syva(syvyys - 1)(f)
      thrown
    }

  "KoutaJsonLayout" should "write an event as one JSON line with the common fields" in {
    val json = parse(layout.toSerializable(event(Level.INFO, "Tallennetaan \"koulutus\"\ntoisella rivillä")))

    json.obj shouldBe List(
      "time"    -> JString("2026-12-16T10:15:30.123Z"),
      "level"   -> JString("INFO"),
      "logger"  -> JString("fi.oph.kouta.service.KoulutusService"),
      "thread"  -> JString("qtp1234-56"),
      "message" -> JString("Tallennetaan \"koulutus\"\ntoisella rivillä")
    )
  }

  it should "write the logging context as root level fields without overriding the common fields" in {
    val context = Map(
      "user"                -> "1.2.246.562.24.1",
      "logMetricsOperation" -> "OVARASIIRTOTIEDOSTOT",
      "level"               -> "DEBUG",
      "thread"              -> "toinen"
    )
    val json    = parse(layout.toSerializable(event(Level.INFO, "Operaatio valmis", context = context)))

    field(json, "level") shouldBe "INFO"
    field(json, "thread") shouldBe "qtp1234-56"
    field(json, "user") shouldBe "1.2.246.562.24.1"
    field(json, "logMetricsOperation") shouldBe "OVARASIIRTOTIEDOSTOT"
  }

  it should "write the stack trace of an error root cause first" in {
    val rootCause = new IllegalStateException("tietokanta ei vastaa")
    val thrown    = new RuntimeException("tallennus epäonnistui", rootCause)
    val json      = parse(layout.toSerializable(event(Level.ERROR, "Jotain meni vikaan", thrown)))
    val lines     = stackTrace(json)

    field(json, "level") shouldBe "ERROR"
    field(json, "message") shouldBe "Jotain meni vikaan"
    lines.head shouldBe "java.lang.IllegalStateException: tietokanta ei vastaa"
    lines should contain("Wrapped by: java.lang.RuntimeException: tallennus epäonnistui")
    lines.exists(_.startsWith("at ")) shouldBe true
    lines.exists(line => line.nonEmpty && line.head.isWhitespace) shouldBe false
  }

  it should "use the exception as the message when the message is empty" in {
    val json = parse(layout.toSerializable(event(Level.ERROR, "", new RuntimeException("kaatui"))))

    field(json, "message") shouldBe "java.lang.RuntimeException: kaatui"
  }

  it should "truncate a long stack trace so that the line fits in one CloudWatch event and keep the root cause" in {
    val rootCause = syva(300)(new IllegalStateException("juurisyy"))
    val thrown = (1 to 40).foldLeft[Throwable](rootCause) { (cause, i) =>
      syva(i)(new RuntimeException(s"kerros $i", cause))
    }
    val line  = layout.toSerializable(event(Level.ERROR, "Jotain meni vikaan", thrown))
    val lines = stackTrace(parse(line))

    line.getBytes(StandardCharsets.UTF_8).length should be < 16 * 1024
    lines.head shouldBe "java.lang.IllegalStateException: juurisyy"
    lines.last shouldBe KoutaJsonLayout.TruncatedMarker
    lines.init.map(_.length + 1).sum should be <= KoutaJsonLayout.MaxStackTraceLength + 1
  }

  it should "not loop forever when the cause chain is circular" in {
    val first  = new RuntimeException("ensimmäinen")
    val second = new RuntimeException("toinen", first)
    first.initCause(second)

    val lines = KoutaJsonLayout.stackTraceLines(second)

    lines.head shouldBe "java.lang.RuntimeException: ensimmäinen"
    lines.count(_.contains("RuntimeException")) shouldBe 2
  }
}
