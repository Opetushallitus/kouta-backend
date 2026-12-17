package fi.oph.kouta.logging.json

import com.fasterxml.jackson.core.JsonFactory
import org.apache.logging.log4j.core.config.Node
import org.apache.logging.log4j.core.config.plugins.{Plugin, PluginFactory}
import org.apache.logging.log4j.core.layout.AbstractStringLayout
import org.apache.logging.log4j.core.{Layout, LogEvent}

import java.io.StringWriter
import java.nio.charset.StandardCharsets
import java.time.format.DateTimeFormatter
import java.time.{Instant, ZoneOffset}
import scala.annotation.tailrec
import scala.collection.JavaConverters._
import scala.collection.mutable.ArrayBuffer

/** Log4j2-layout, joka muotoilee lokitapahtuman yhdeksi JSON-riviksi. Käytössä kouta-backendin ja ovara-eräajon
  * (ovara-kouta) sovelluslokeissa, jotka päätyvät CloudWatchiin.
  *
  * Kentät ovat samat kuin suorituspalvelun, atarun ja hakukohderyhmäpalvelun JSON-lokeissa: time, level, logger,
  * message, lokituskonteksti (MDC) juuritason kenttinä sekä virheen stack_trace rivitaulukkona. Lisäksi kirjoitetaan
  * säikeen nimi kenttään thread, jotta saman pyynnön rivit voi yhdistää toisiinsa. Cloud-basen
  * ovara-metrics-stackin metriikkasuodattimet käyttävät kenttiä level ja logMetricsOperation.
  *
  * Layout otetaan käyttöön log4j2.xml:ssä: Configuration-elementille attribuutti
  * packages="fi.oph.kouta.logging.json" ja appenderin layoutiksi <KoutaJsonLayout/>. Layout löytyy
  * pakettiskannauksella, koska Log4j2:n käännösaikainen pluginien välimuistitiedosto (Log4j2Plugins.dat) ei synny
  * Scala-luokista eikä säily ehjänä fat jarissa ilman erillistä shade-transformeria.
  */
@Plugin(name = "KoutaJsonLayout", category = Node.CATEGORY, elementType = Layout.ELEMENT_TYPE, printObject = true)
class KoutaJsonLayout extends AbstractStringLayout(StandardCharsets.UTF_8) {
  import KoutaJsonLayout._

  override def toSerializable(event: LogEvent): String = {
    val writer    = new StringWriter()
    val generator = jsonFactory.createGenerator(writer)
    val thrown    = Option(event.getThrown)
    val message   = Option(event.getMessage).flatMap(m => Option(m.getFormattedMessage)).getOrElse("")

    generator.writeStartObject()
    generator.writeStringField("time", timeFormatter.format(Instant.ofEpochMilli(event.getTimeMillis)))
    generator.writeStringField("level", event.getLevel.name())
    generator.writeStringField("logger", event.getLoggerName)
    generator.writeStringField("thread", event.getThreadName)
    generator.writeStringField("message", if (message.trim.isEmpty) thrown.map(_.toString).getOrElse(message) else message)
    // Konteksti ei saa korvata peruskenttiä. Tyhjät arvot jätetään pois.
    event.getContextData.toMap.asScala.foreach { case (key, value) =>
      if (value != null && !reservedFields.contains(key)) generator.writeStringField(key, value)
    }
    thrown.foreach { t =>
      generator.writeArrayFieldStart("stack_trace")
      stackTraceLines(t).foreach(generator.writeString)
      generator.writeEndArray()
    }
    generator.writeEndObject()
    generator.close()
    writer.append('\n').toString
  }
}

object KoutaJsonLayout {

  @PluginFactory
  def createLayout(): KoutaJsonLayout = new KoutaJsonLayout()

  /** Stack tracen enimmäispituus merkkeinä. Fargate pilkkoo stdoutiin kirjoitetun yli 16 kilotavun lokirivin
    * (ovara-eräajo) useaksi CloudWatch-tapahtumaksi, jolloin rivi ei ole enää JSONia eikä metriikkasuodatin
    * tunnista virhettä.
    */
  val MaxStackTraceLength = 12000

  val TruncatedMarker = "... (stack trace katkaistu)"

  private val reservedFields = Set("time", "level", "logger", "thread", "message", "stack_trace")

  private val timeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)

  private val jsonFactory = new JsonFactory()

  /** Stack trace riveinä samassa muodossa kuin muiden palveluiden JSON-lokeissa: juurisyy ensin ja sitä
    * ympäröivät poikkeukset Wrapped by -riveinä, rivit ilman sisennystä. Juurisyy ensin, jotta se säilyy, kun pitkä
    * stack trace katkaistaan enimmäispituuteen.
    */
  def stackTraceLines(thrown: Throwable): Seq[String] = {
    val rootCauseFirst = causeChain(thrown)
    // Kunkin poikkeuksen pari on sitä ympäröivä poikkeus; uloimmalla sellaista ei ole.
    val enclosing = rootCauseFirst.drop(1).map(Option(_)) :+ None
    val lines = rootCauseFirst.zip(enclosing).zipWithIndex.flatMap { case ((throwable, enclosedBy), index) =>
      throwableLines(throwable, enclosedBy, rootCause = index == 0)
    }
    truncate(lines)
  }

  /** Poikkeus ja sen syyt juurisyystä uloimpaan. Katkaisee kehän, jos syyketju viittaa itseensä. */
  private def causeChain(thrown: Throwable): List[Throwable] = {
    @tailrec
    def collect(chain: List[Throwable], current: Throwable): List[Throwable] =
      if (current == null || chain.exists(_ eq current)) chain
      else collect(current :: chain, current.getCause)
    collect(Nil, thrown)
  }

  /** Yhden poikkeuksen rivit: otsikko, omat kehykset ja maininta ympäröivän poikkeuksen kanssa yhteisistä. */
  private def throwableLines(throwable: Throwable, enclosedBy: Option[Throwable], rootCause: Boolean): Seq[String] = {
    val trace  = throwable.getStackTrace
    val common = enclosedBy.map(e => commonFrameCount(trace, e.getStackTrace)).getOrElse(0)
    val header = (if (rootCause) "" else "Wrapped by: ") + throwable
    val frames = trace.take(trace.length - common).map(frame => s"at $frame")
    val omitted = if (common > 0) Seq(s"... $common common frames omitted") else Seq.empty
    header +: (frames ++ omitted)
  }

  /** Montako kutsupinon viimeistä kehystä on samoja kuin ympäröivän poikkeuksen kutsupinossa. */
  private def commonFrameCount(trace: Array[StackTraceElement], enclosingTrace: Array[StackTraceElement]): Int =
    trace.reverseIterator.zip(enclosingTrace.reverseIterator).takeWhile { case (a, b) => a == b }.size

  /** Rivit alusta niin pitkälle kuin enimmäispituuteen mahtuu. Jos rivejä jää pois, loppuun lisätään katkaisusta
    * kertova rivi.
    */
  private def truncate(lines: Seq[String]): Seq[String] = {
    val kept      = ArrayBuffer[String]()
    val remaining = lines.iterator
    var length    = 0
    var truncated = false
    while (!truncated && remaining.hasNext) {
      val line = remaining.next()
      val room = MaxStackTraceLength - length
      if (line.length > room) {
        if (room > 0) kept += line.substring(0, room)
        kept += TruncatedMarker
        truncated = true
      } else {
        kept += line
        length += line.length + 1
      }
    }
    kept
  }
}
