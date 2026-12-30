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

import java.time.{Instant, LocalDateTime, ZoneId}
import java.util.UUID
import scala.sys.exit
import scala.util.{Failure, Success, Try}

object SiirtotiedostoApp extends Logging with KoutaJsonFormats {
  def main(args: Array[String]): Unit = {
    KoutaConfigurationFactory.init()
    val opId = UUID.randomUUID();
    val latestSiirtotiedostoData = SiirtotiedostoRaportointiService.findLatestSiirtotiedostoData()
    val executionStartedAt        = Instant.now()
    val currentDatetime          = LocalDateTime.ofInstant(executionStartedAt, ZoneId.systemDefault())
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
      Some(currentDatetime),
      executionStartedAt.toEpochMilli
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
    SimpleDatabaseAccessor.destroy()
    exit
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
      windowEnd: Option[LocalDateTime],
      executionStartedAtEpochMillis: Long
  ): Either[String, SiirtotiedostoInfo] = {
    var koulutukset, toteutukset, hakukohteet, haut, valintaperusteet, sorakuvaukset, oppilaitoksetJaOsat,
        pistetiedot: Option[Int] = None
    Try[SiirtotiedostoCounts] {
      val koulutusResult = SiirtotiedostoRaportointiService.saveKoulutukset(
        operationId, windowStart, windowEnd, executionStartedAtEpochMillis
      )
      koulutukset = Some(koulutusResult.count)
      val toteutusResult = SiirtotiedostoRaportointiService.saveToteutukset(
        operationId, windowStart, windowEnd, executionStartedAtEpochMillis
      )
      toteutukset = Some(toteutusResult.count)
      val hakukohdeResult = SiirtotiedostoRaportointiService.saveHakukohteet(
        operationId, windowStart, windowEnd, executionStartedAtEpochMillis
      )
      hakukohteet = Some(hakukohdeResult.count)
      val hakuResult = SiirtotiedostoRaportointiService.saveHaut(
        operationId, windowStart, windowEnd, executionStartedAtEpochMillis
      )
      haut = Some(hakuResult.count)
      val valintaperusteResult = SiirtotiedostoRaportointiService.saveValintaperusteet(
        operationId, windowStart, windowEnd, executionStartedAtEpochMillis
      )
      valintaperusteet = Some(valintaperusteResult.count)
      val sorakuvausResult = SiirtotiedostoRaportointiService.saveSorakuvaukset(
        operationId, windowStart, windowEnd, executionStartedAtEpochMillis
      )
      sorakuvaukset = Some(sorakuvausResult.count)
      val oppilaitosJaOsaResult = SiirtotiedostoRaportointiService.saveOppilaitoksetJaOsat(
        operationId, windowStart, windowEnd, executionStartedAtEpochMillis
      )
      oppilaitoksetJaOsat = Some(oppilaitosJaOsaResult.count)
      val pistehistoriaResult = SiirtotiedostoRaportointiService.savePistehistoria(
        operationId, windowStart, windowEnd, executionStartedAtEpochMillis
      )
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
