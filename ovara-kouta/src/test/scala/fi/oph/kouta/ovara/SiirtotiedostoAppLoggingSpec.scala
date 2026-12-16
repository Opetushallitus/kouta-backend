package fi.oph.kouta.ovara

import com.hubspot.jinjava.Jinjava
import org.apache.logging.log4j.core.LoggerContext
import org.apache.logging.log4j.core.config.ConfigurationSource
import org.apache.logging.log4j.core.config.xml.XmlConfiguration
import org.apache.logging.slf4j.{Log4jLogger, Log4jMarkerFactory}
import org.json4s._
import org.json4s.jackson.JsonMethods
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers
import org.slf4j.MDC

import java.io.{ByteArrayInputStream, ByteArrayOutputStream, PrintStream}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths}

class SiirtotiedostoAppLoggingSpec extends AnyFlatSpec with Matchers {

  private val loggerName = "fi.oph.kouta.ovara.SiirtotiedostoApp"

  /** Ajaa lokituksen eräajon käyttöön otettavalla konfiguraatiolla (oph-configuration/log4j2.xml.template) ja
    * palauttaa stdoutiin kirjoitetut rivit.
    */
  private def logWithDeployedConfiguration(log: org.slf4j.Logger => Unit): List[String] = {
    val template = Paths.get("src/main/resources/oph-configuration/log4j2.xml.template")
    val xml = new Jinjava()
      .render(new String(Files.readAllBytes(template), StandardCharsets.UTF_8), new java.util.HashMap[String, Object]())
    val originalOut = System.out
    val captured    = new ByteArrayOutputStream()
    // Console-appender ottaa System.outin talteen käynnistyessään, joten se vaihdetaan ennen konfiguraation latausta.
    System.setOut(new PrintStream(captured, true, "UTF-8"))
    val context = new LoggerContext("ovara-kouta-log4j2-template")
    try {
      val source = new ConfigurationSource(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)))
      context.start(new XmlConfiguration(context, source))
      log(new Log4jLogger(new Log4jMarkerFactory(), context.getLogger(loggerName), loggerName))
    } finally {
      context.stop()
      System.setOut(originalOut)
    }
    captured.toString("UTF-8").split("\n").toList.filter(_.nonEmpty)
  }

  private def field(json: JValue, name: String): Option[String] = (json \ name) match {
    case JString(value) => Some(value)
    case _              => None
  }

  // Jos layoutia ei löydy (esim. packages-attribuutti puuttuu), Log4j2 kirjoittaa lokin oletusmuotoilulla eikä
  // kaadu, jolloin cloud-basen metriikkasuodattimet eivät tunnistaisi virheitä eivätkä valmistumista.
  "Deployed log4j2 configuration" should "write errors to stdout as JSON lines" in {
    val lines = logWithDeployedConfiguration { log =>
      log.error("Jotain meni vikaan muodostettaessa siirtotiedostoa:", new RuntimeException("kaatui"))
    }

    lines should have size 1
    val json = JsonMethods.parse(lines.head)
    field(json, "level") shouldBe Some("ERROR")
    field(json, "logger") shouldBe Some(loggerName)
    (json \ "stack_trace")(0) shouldBe JString("java.lang.RuntimeException: kaatui")
  }

  "SiirtotiedostoApp" should "mark only the completion line with logMetricsOperation" in {
    val lines = logWithDeployedConfiguration { log =>
      SiirtotiedostoApp.logOperationCompleted(log)
      log.info("Jälkeenpäin")
    }

    lines should have size 2
    val completion = JsonMethods.parse(lines.head)
    field(completion, "level") shouldBe Some("INFO")
    field(completion, "message") shouldBe Some("Operaatio OVARASIIRTOTIEDOSTOT valmis")
    field(completion, "logMetricsOperation") shouldBe Some("OVARASIIRTOTIEDOSTOT")

    // Valmistumismerkintä ei saa jäädä lokituskontekstiin seuraaville riveille.
    field(JsonMethods.parse(lines(1)), "logMetricsOperation") shouldBe None
    MDC.get(SiirtotiedostoApp.LogMetricsOperationKey) shouldBe null
  }
}
