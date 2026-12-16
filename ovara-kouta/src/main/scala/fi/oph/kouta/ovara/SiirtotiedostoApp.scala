package fi.oph.kouta.ovara

import fi.oph.kouta.config.KoutaConfigurationFactory
import fi.oph.kouta.domain.siirtotiedosto.{
  Siirtotiedosto,
  SiirtotiedostoCounts,
  SiirtotiedostoDateTimeFormat,
  SiirtotiedostoInfo
}
import fi.oph.kouta.logging.Logging
import fi.oph.kouta.repository.SimpleDatabaseAccessor
import fi.oph.kouta.service.SiirtotiedostoRaportointiService
import fi.oph.kouta.util.KoutaJsonFormats
import org.json4s.jackson.Serialization.writePretty
import org.slf4j.{Logger, MDC}

import java.time.LocalDateTime
import java.util.UUID
import scala.sys.exit
import scala.util.{Failure, Success, Try}

object SiirtotiedostoApp extends Logging with KoutaJsonFormats {

  /** Lokituskontekstin (MDC) avain, jonka arvo kirjoitetaan JSON-lokirivin juuritason kenttään. */
  val LogMetricsOperationKey = "logMetricsOperation"

  /** Onnistuneen ajon valmistumisrivin logMetricsOperation-kentän arvo. Cloud-basen ovara-metrics-stack valvoo
    * eräajon valmistumista tämän perusteella.
    */
  val LogMetricsOperation = "OVARASIIRTOTIEDOSTOT"

  def main(args: Array[String]): Unit = {
    val exitCode =
      try {
        run()
        0
      } catch {
        // Myös konfiguraation luvun ja tietokantayhteyden virheet lokitetaan JSON-muodossa, jotta virhehälytys
        // tunnistaa ne.
        case t: Throwable =>
          logger.error(s"Siirtotiedosto operation failed unexpectedly: $t", t)
          1
      }
    exit(exitCode)
  }

  private def run(): Unit = {
    KoutaConfigurationFactory.init()
    val opId = UUID.randomUUID();
    val latestSiirtotiedostoData = SiirtotiedostoRaportointiService.findLatestSiirtotiedostoData()
    val currentDatetime          = LocalDateTime.now()
    logger.info("Launching siirtotiedosto operation {}", opId)

    val newSiirtotiedostoData = latestSiirtotiedostoData match {
      case Some(existingData) if existingData.success.getOrElse(false) =>
        siirtotiedostoData(opId, Some(existingData.windowEnd), currentDatetime)
      case Some(existingData) => siirtotiedostoData(opId, existingData.windowStart, currentDatetime) // retry previous
      case _                  => siirtotiedostoData(opId, None, currentDatetime)
    }
    SiirtotiedostoRaportointiService.saveSiirtotiedostoData(newSiirtotiedostoData)
    val siirtotiedostoOpResults = createSiirtotiedostot(
      newSiirtotiedostoData.id,
      newSiirtotiedostoData.windowStartAsLocalDate(),
      Some(currentDatetime)
    )
    val updatedSiirtotiedostoData = siirtotiedostoOpResults match {
      case Right(siirtotiedostoInfo: SiirtotiedostoInfo) =>
        val data = newSiirtotiedostoData.copy(
          runEnd = Some(LocalDateTime.now()),
          info = Some(siirtotiedostoInfo),
          success = Some(true)
        )
        logger.info("Generated siirtotiedostot {}", writePretty(data))
        data

      case Left(errorMsg: String) =>
        val data = newSiirtotiedostoData.copy(
          runEnd = Some(LocalDateTime.now()),
          success = Some(false),
          errorMessage = Some(errorMsg)
        )
        logger.error("Siirtotiedosto generation failed; {}", writePretty(data))
        data
    }
    SiirtotiedostoRaportointiService.saveSiirtotiedostoData(updatedSiirtotiedostoData)
    if (updatedSiirtotiedostoData.success.contains(true)) {
      logOperationCompleted(logger)
    }
    SimpleDatabaseAccessor.destroy()
  }

  /** Lokittaa valmistumismerkinnän CloudWatchin lokimetriikkaa varten. Operaation nimi kirjoitetaan viestin lisäksi
    * juuritason kenttään logMetricsOperation, jota metriikkasuodatin käyttää.
    */
  private[ovara] def logOperationCompleted(log: Logger): Unit = {
    val previous = MDC.get(LogMetricsOperationKey)
    MDC.put(LogMetricsOperationKey, LogMetricsOperation)
    try log.info(s"Operaatio $LogMetricsOperation valmis")
    finally if (previous == null) MDC.remove(LogMetricsOperationKey) else MDC.put(LogMetricsOperationKey, previous)
  }

  private def siirtotiedostoData(opId: UUID, windowStart: Option[String], currentDatetime: LocalDateTime) =
    Siirtotiedosto(
      opId,
      windowStart,
      SiirtotiedostoDateTimeFormat.format(currentDatetime),
      currentDatetime,
      None,
      None,
      None,
      None
    )

  private def createSiirtotiedostot(
      operationId: UUID,
      windowStart: Option[LocalDateTime],
      windowEnd: Option[LocalDateTime]
  ): Either[String, SiirtotiedostoInfo] = {
    var koulutukset, toteutukset, hakukohteet, haut, valintaperusteet, sorakuvaukset, oppilaitoksetJaOsat,
        pistetiedot: Option[Int] = None
    Try[SiirtotiedostoCounts] {
      val koulutusResult = SiirtotiedostoRaportointiService.saveKoulutukset(operationId, windowStart, windowEnd)
      koulutukset = Some(koulutusResult.count)
      val toteutusResult = SiirtotiedostoRaportointiService.saveToteutukset(operationId, windowStart, windowEnd)
      toteutukset = Some(toteutusResult.count)
      val hakukohdeResult = SiirtotiedostoRaportointiService.saveHakukohteet(operationId, windowStart, windowEnd)
      hakukohteet = Some(hakukohdeResult.count)
      val hakuResult = SiirtotiedostoRaportointiService.saveHaut(operationId, windowStart, windowEnd)
      haut = Some(hakuResult.count)
      val valintaperusteResult = SiirtotiedostoRaportointiService.saveValintaperusteet(operationId, windowStart, windowEnd)
      valintaperusteet = Some(valintaperusteResult.count)
      val sorakuvausResult = SiirtotiedostoRaportointiService.saveSorakuvaukset(operationId, windowStart, windowEnd)
      sorakuvaukset = Some(sorakuvausResult.count)
      val oppilaitosJaOsaResult = SiirtotiedostoRaportointiService.saveOppilaitoksetJaOsat(operationId, windowStart, windowEnd)
      oppilaitoksetJaOsat = Some(oppilaitosJaOsaResult.count)
      val pistehistoriaResult = SiirtotiedostoRaportointiService.savePistehistoria(operationId, windowStart, windowEnd)
      pistetiedot = Some(pistehistoriaResult.count)
      SiirtotiedostoCounts(
        koulutukset,
        toteutukset,
        hakukohteet,
        haut,
        valintaperusteet,
        sorakuvaukset,
        oppilaitoksetJaOsat,
        pistetiedot
      )

    } match {
      case Success(counts: SiirtotiedostoCounts) => Right(SiirtotiedostoInfo(Some(counts)))
      case Failure(exception: Throwable)         =>
        logger.error(s"Jotain meni vikaan muodostettaessa siirtotiedostoa:", exception)
        Left(exception.getMessage)
    }
  }
}
