package fi.oph.kouta.logging.json

import com.hubspot.jinjava.Jinjava
import org.apache.logging.log4j.core.LoggerContext
import org.apache.logging.log4j.core.config.ConfigurationSource
import org.apache.logging.log4j.core.config.xml.XmlConfiguration
import org.json4s._
import org.json4s.jackson.JsonMethods
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers

import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths}
import scala.collection.JavaConverters._

class Log4j2ConfigurationSpec extends AnyFlatSpec with Matchers {

  private val loggerName = "fi.oph.kouta.service.KoulutusService"

  // Palvelun käyttöön otettava konfiguraatio on oph-configuration/log4j2.xml.template. Jos layoutia ei löydy
  // (esim. packages-attribuutti puuttuu), Log4j2 kirjoittaa lokin oletusmuotoilulla eikä kaadu, joten virhe jäisi
  // huomaamatta ilman tätä testiä.
  "Deployed log4j2 configuration" should "write the application log as JSON lines" in {
    val logDir   = Files.createTempDirectory("kouta-backend-logs")
    val template = Paths.get("src/main/resources/oph-configuration/log4j2.xml.template")
    val xml = new Jinjava()
      .render(new String(Files.readAllBytes(template), StandardCharsets.UTF_8), new java.util.HashMap[String, Object]())
      .replace("/root/logs", logDir.toString)
    val context = new LoggerContext("kouta-backend-log4j2-template")
    try {
      val source = new ConfigurationSource(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)))
      context.start(new XmlConfiguration(context, source))
      context.getLogger(loggerName).error("Jotain meni vikaan", new RuntimeException("kaatui"))
      context.getLogger(loggerName).info("Kaikki hyvin")
    } finally {
      context.stop()
    }

    val lines = Files.readAllLines(logDir.resolve("oph-kouta-backend.log"), StandardCharsets.UTF_8).asScala.toList
    lines should have size 2

    val error = JsonMethods.parse(lines.head)
    (error \ "level") shouldBe JString("ERROR")
    (error \ "logger") shouldBe JString(loggerName)
    (error \ "message") shouldBe JString("Jotain meni vikaan")
    (error \ "stack_trace")(0) shouldBe JString("java.lang.RuntimeException: kaatui")

    (JsonMethods.parse(lines(1)) \ "level") shouldBe JString("INFO")
  }
}
