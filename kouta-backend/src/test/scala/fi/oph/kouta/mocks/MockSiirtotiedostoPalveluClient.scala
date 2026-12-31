package fi.oph.kouta.mocks

import fi.oph.kouta.client.SiirtotiedostoPalveluClient
import org.json4s.jackson.Serialization.write

import java.util.UUID
import scala.collection.mutable.ListBuffer

case class SiirtotiedostoSaveCall(operationId: UUID, operationSubId: Int, executionStartedAtEpochMillis: Long)

class MockSiirtotiedostoPalveluClient extends SiirtotiedostoPalveluClient {
  val contentBuffer: ListBuffer[String] = new ListBuffer[String]();
  val saveCalls: ListBuffer[SiirtotiedostoSaveCall] = ListBuffer()
  override def saveSiirtotiedosto[T](
      contentType: String,
      content: Seq[T],
      operationId: UUID,
      operationSubId: Int,
      executionStartedAtEpochMillis: Long
  ): String = {
    contentBuffer += write(content)
    saveCalls += SiirtotiedostoSaveCall(operationId, operationSubId, executionStartedAtEpochMillis)
    s"$contentType, yhteensä ${content.size} kpl tallennettu S3 buckettiin avaimella kouta/kouta_entiteetit-12345.json"
  }

  def last(): String = contentBuffer.last
  def head(): String = contentBuffer.head
  def clearContents(): Unit = {
    contentBuffer.clear()
    saveCalls.clear()
  }
  def numberOfContentItems = contentBuffer.size
}
