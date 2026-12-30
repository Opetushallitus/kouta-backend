package fi.oph.kouta.integration

import fi.oph.kouta.TestData
import fi.oph.kouta.TestOids.{AmmOid, ChildOid, EvilChildOid, EvilGrandChildOid, GrandChildOid, HkiYoOid, LukioOid, OphOid, ParentOid, YoOid}
import fi.oph.kouta.domain.{Ajanjakso, AlkamiskausiJaVuosi, Julkaistu, KoulutuksenAlkamiskausi}
import fi.oph.kouta.domain.oid.{HakuOid, KoulutusOid, OrganisaatioOid, RootOrganisaatioOid, ToteutusOid}
import fi.oph.kouta.integration.fixture.SiirtotiedostoFixture
import fi.oph.kouta.mocks.LokalisointiServiceMock
import org.json4s.JsonAST.{JArray, JNothing}
import org.json4s.jackson.JsonMethods.parse
import slick.jdbc.PostgresProfile.api._

import java.time.LocalDateTime
import java.util.UUID

class SiirtotiedostoSpec extends KoutaIntegrationSpec with SiirtotiedostoFixture with LokalisointiServiceMock {
  var sorakuvausId1, sorakuvausId2, sorakuvausId3: UUID                        = _
  var valintaperusteId1, valintaperusteId2, valintaperusteId3: UUID            = _
  var koulutusOid1, koulutusOid2, koulutusOid3, lukioKoulutusOid: String       = _
  var toteutusOid1, toteutusOid2, toteutusOid3, lukioToteutusOid: String       = _
  var ebKoulutusOid, ebToteutusOid: String                                     = _
  var tarjoajatonKoulutusOid, tarjoajatonToteutusOid: String                   = _
  var hakuOid1, hakuOid2, hakuOid3: String                                     = _
  var hakukohdeOid1, hakukohdeOid2, hakukohdeOid3: String                      = _
  val oppilaitosOid1                                                           = ChildOid
  val oppilaitosOid2                                                           = AmmOid
  val oppilaitosOid3                                                           = LukioOid
  val oppilaitoksenOsaOid1                                                     = EvilChildOid
  val oppilaitoksenOsaOid2                                                     = GrandChildOid
  val oppilaitoksenOsaOid3                                                     = EvilGrandChildOid

  val nbrOfInitialOppilaitokset = maxNumberOfItemsInOneWrite - 5;
  val initialOppilaitosOids = (1 to nbrOfInitialOppilaitokset).map(i => s"1.2.246.562.10.000000000${i + 10}")

  override def beforeAll(): Unit = {
    super.beforeAll()
    // Korkeakouluhaun kohdejoukko (YOS-testi) lisätään ennen ensimmäistä hakua, koska koodistovastaus cachetetaan
    mockKoodistoResponse(
      "haunkohdejoukko",
      Seq(
        ("haunkohdejoukko_17", 1, None),
        ("haunkohdejoukko_15", 1, None),
        ("haunkohdejoukko_05", 3, None),
        ("haunkohdejoukko_12", 1, None)
      )
    )
    mockLokalisointiResponse("yleiset.opintopistetta")
    mockLokalisointiResponse("toteutuslomake.lukionYleislinjaNimiOsa")

    // Lisätään kantaan ensin alustavaa dataa niin että kantahaku / bukettiin kirjoitus tapahtuu useassa osassa
    // Tämä tehdään koulutuksille, toteutuksille ja oppilaitoksille + osille
    for (i <- 1 to maxNumberOfItemsInOneWrite) {
      val koulutusOid = put(koulutus, ophSession)
      put(toteutus(koulutusOid), ophSession)
    }
    initialOppilaitosOids.foreach(oid => put(oppilaitos(oid), ophSession))

    sorakuvausId1 = put(sorakuvaus, ophSession)
    sorakuvausId2 = put(sorakuvaus, ophSession)
    sorakuvausId3 = put(sorakuvaus, ophSession)
    koulutusOid1 = put(koulutus.copy(sorakuvausId = Some(sorakuvausId1)), ophSession)
    koulutusOid2 = put(koulutus.copy(sorakuvausId = Some(sorakuvausId2)), ophSession)
    koulutusOid3 = put(koulutus.copy(sorakuvausId = Some(sorakuvausId3)), ophSession)
    lukioKoulutusOid = put(TestData.LukioKoulutus, ophSession)
    toteutusOid1 = put(toteutus(koulutusOid1), ophSession)
    toteutusOid2 = put(toteutus(koulutusOid2), ophSession)
    toteutusOid3 = put(toteutus(koulutusOid3), ophSession)
    lukioToteutusOid = put(TestData.LukioToteutus.copy(koulutusOid = KoulutusOid(lukioKoulutusOid), nimi = Map()), ophSession)
    ebKoulutusOid = put(TestData.LukioKoulutus.copy(koulutuksetKoodiUri = Seq("koulutus_301104#1")), ophSession)
    ebToteutusOid = put(TestData.LukioToteutus.copy(koulutusOid = KoulutusOid(ebKoulutusOid)), ophSession)
    tarjoajatonKoulutusOid = put(TestData.LukioKoulutus, ophSession)
    tarjoajatonToteutusOid =
      put(TestData.LukioToteutus.copy(koulutusOid = KoulutusOid(tarjoajatonKoulutusOid), nimi = Map()), ophSession)
    // Koulutus, jolla on toteutus mutta ei yhtään tarjoajaa, ei pitäisi olla mahdollinen normaalisti, mutta
    // sellainen ei saa kaataa siirtotiedoston muodostusta
    db.runBlocking(sqlu"""delete from koulutusten_tarjoajat where koulutus_oid = $tarjoajatonKoulutusOid""")
    hakuOid1 = put(haku, ophSession);
    hakuOid2 = put(haku, ophSession);
    hakuOid3 = put(haku, ophSession);
    valintaperusteId1 = put(valintaperuste, ophSession)
    valintaperusteId2 = put(valintaperuste, ophSession)
    valintaperusteId3 = put(valintaperuste, ophSession)
    hakukohdeOid1 =
      put(withValintaperusteenValintakokeet(hakukohde(toteutusOid1, hakuOid1, valintaperusteId1)), ophSession)
    hakukohdeOid2 =
      put(withValintaperusteenValintakokeet(hakukohde(toteutusOid2, hakuOid2, valintaperusteId2)), ophSession)
    hakukohdeOid3 =
      put(withValintaperusteenValintakokeet(hakukohde(toteutusOid3, hakuOid3, valintaperusteId3)), ophSession)
    put(oppilaitos(oppilaitosOid1.s), ophSession)
    put(oppilaitos(oppilaitosOid2.s), ophSession)
    put(oppilaitos(oppilaitosOid3.s), ophSession)
    when(mockOrganisaatioServiceClient.getOrganisaatioWithOidFromCache(oppilaitoksenOsaOid1)).
      thenReturn(TestData.organisaatioServiceOrgChild.copy(oid = oppilaitoksenOsaOid1.s))
    when(mockOrganisaatioServiceClient.getOrganisaatioWithOidFromCache(oppilaitoksenOsaOid2)).
      thenReturn(TestData.organisaatioServiceOrgChild.copy(oid = oppilaitoksenOsaOid2.s))
    when(mockOrganisaatioServiceClient.getOrganisaatioWithOidFromCache(oppilaitoksenOsaOid3)).
      thenReturn(TestData.organisaatioServiceOrgChild.copy(oid = oppilaitoksenOsaOid3.s))
    val oph = TestData.organisaatioServiceOrg.copy(oid = OphOid.s)
    val parent = TestData.organisaatioServiceOrg.copy(oid = ParentOid.s)
    val child = TestData.organisaatioServiceOrg.copy(oid = ChildOid.s)
    when(mockOrganisaatioServiceClient.getOrganisaatiotWithOidsFromCache(Seq(ChildOid, ParentOid, OphOid))).
      thenReturn(Seq(child, parent, oph))

    put(oppilaitoksenOsa(oppilaitoksenOsaOid1.s, oppilaitosOid1.s), ophSession)
    put(oppilaitoksenOsa(oppilaitoksenOsaOid2.s, oppilaitosOid2.s), ophSession)
    put(oppilaitoksenOsa(oppilaitoksenOsaOid3.s, oppilaitosOid3.s), ophSession)
    storeAsiasanat()
    storeAmmattinimikkeet()
  }

  "Save koulutukset" should "save koulutukset in bulks according to max limit with given timerange" in {
    doGet("koulutukset", dayBefore, dayAfter, 200)
    verifyLatestContents(Seq(koulutusOid1, koulutusOid2, koulutusOid3, lukioKoulutusOid, ebKoulutusOid, tarjoajatonKoulutusOid), "oid")
    nbrOfContentItems() should equal(2)
  }

  it should "use the same execution start for all files in one operation" in {
    clearSiirtotiedostoContents()
    val beforeRequest = System.currentTimeMillis()
    doGet("koulutukset", dayBefore, dayAfter, 200)
    val afterRequest = System.currentTimeMillis()

    val saveCalls = siirtotiedostoPalveluClient.saveCalls.toSeq
    saveCalls.size should equal(2)
    saveCalls.map(_.operationId).distinct.size should equal(1)
    saveCalls.map(_.operationSubId) should equal(Seq(1, 2))
    saveCalls.map(_.executionStartedAtEpochMillis).distinct.size should equal(1)
    saveCalls.head.executionStartedAtEpochMillis should be >= beforeRequest
    saveCalls.head.executionStartedAtEpochMillis should be <= afterRequest
  }

  it should "save koulutuksen tarjoajat as organisaatio oids and koulutuksetKoodiUri as koodiUris" in {
    doGet("koulutukset", dayBefore, dayAfter, 200)
    val items = parse(lastSiirtotiedostoContent()).asInstanceOf[JArray].arr
    def item(oid: String) = items.find(item => (item \ "oid").extract[String] == oid).get

    // Toteutuksen tallennus lisää tarjoajien oppilaitokset koulutuksen tarjoajiksi, joten verrataan kannan sisältöön
    val lukioKoulutuksenTarjoajat = db.runBlocking(
      sql"""select tarjoaja_oid from koulutusten_tarjoajat where koulutus_oid = $lukioKoulutusOid""".as[String]
    )
    lukioKoulutuksenTarjoajat should not be empty
    (item(lukioKoulutusOid) \ "tarjoajat").extract[List[String]] should contain theSameElementsAs lukioKoulutuksenTarjoajat
    (item(lukioKoulutusOid) \ "koulutuksetKoodiUri").extract[List[String]] should equal(List("koulutus_301101#1"))
    (item(tarjoajatonKoulutusOid) \ "tarjoajat").extract[List[String]] shouldBe empty
    (item(tarjoajatonKoulutusOid) \ "koulutuksetKoodiUri").extract[List[String]] should equal(List("koulutus_301101#1"))
  }

  it should "fail to create koulutukset transfer file without OPH Pääkäyttäjä role" in {
    doGet("koulutukset", dayBefore, dayAfter, 403, otherRoleSession)
  }

  "Save toteutukset" should "save toteutukset in bulks according to max limit with given timerange" in {
    clearSiirtotiedostoContents()
    doGet("toteutukset", None, dayAfter, 200)
    verifyLatestContents(Seq(toteutusOid1, toteutusOid2, toteutusOid3, lukioToteutusOid, ebToteutusOid, tarjoajatonToteutusOid), "oid")
    nbrOfContentItems() should equal(2)
  }

  it should "use toteutus nimi as esitysnimi for EB- and DIA-lukiokoulutus and generate esitysnimi for other lukiokoulutus" in {
    doGet("toteutukset", None, dayAfter, 200)
    val items = parse(lastSiirtotiedostoContent()).asInstanceOf[JArray].arr
    def esitysnimi(oid: String) =
      (items.find(item => (item \ "oid").extract[String] == oid).get \ "enrichedData" \ "esitysnimi").extract[Map[String, String]]

    esitysnimi(ebToteutusOid) should equal(Map("fi" -> "nimi", "sv" -> "nimi sv"))
    esitysnimi(lukioToteutusOid) should not be empty
    esitysnimi(tarjoajatonToteutusOid) should equal(esitysnimi(lukioToteutusOid))
  }

  it should "fail to create toteutukset transfer file without OPH Pääkäyttäjä role" in {
    doGet("toteutukset", dayBefore, dayAfter, 403, otherRoleSession)
  }

  "Save hakukohteet" should "save hakukohteet as requested with given timerange" in {
    doGet("hakukohteet", dayBefore, dayAfter, 200)
    verifyLatestContents(Seq(hakukohdeOid1, hakukohdeOid2, hakukohdeOid3), "oid")
  }

  it should "add paateltyAlkamiskausi paateltyAlkamisajankohta johtaaTutkintoon kuuluuYosinPiiriin and yhdenPaikanSaanto" in {
    doGet("hakukohteet", dayBefore, dayAfter, 200)
    val raporttiItem = parse(lastSiirtotiedostoContent())
      .asInstanceOf[JArray]
      .arr
      .find(item => (item \ "oid").extract[String] == hakukohdeOid1)
      .get
    get(s"$HakukohdePath/$hakukohdeOid1", headers = Seq(sessionHeader(ophSession))) {
      status should equal(200)
      val apiEnrichedData = parse(body) \ "_enrichedData"
      for (
        field <- Seq(
          "paateltyAlkamiskausi",
          "paateltyAlkamisajankohta",
          "johtaaTutkintoon",
          "kuuluuYosinPiiriin",
          "yhdenPaikanSaanto"
        )
      ) {
        withClue(field) {
          apiEnrichedData \ field should not equal JNothing
          raporttiItem \ "enrichedData" \ field should equal(apiEnrichedData \ field)
        }
      }
      // koulutusasteKoodiUrit palautetaan rajapinnassa, mutta sitä ei viedä siirtotiedostoon
      withClue("koulutusasteKoodiUrit") {
        apiEnrichedData \ "koulutusasteKoodiUrit" should not equal JNothing
        raporttiItem \ "enrichedData" \ "koulutusasteKoodiUrit" should equal(JNothing)
      }
    }
  }

  it should "fail to create hakukohteet transfer file without OPH Pääkäyttäjä role" in {
    doGet("hakukohteet", dayBefore, dayAfter, 403, otherRoleSession)
  }

  "Save haut" should "save haut as requested with given timerange" in {
    doGet("haut", None, dayAfter, 200)
    verifyLatestContents(Seq(hakuOid1, hakuOid2, hakuOid3), "oid")
  }

  it should "fail to create haut transfer file without OPH Pääkäyttäjä role" in {
    doGet("haut", dayBefore, dayAfter, 403, otherRoleSession)
  }

  "Save sorakuvaukset" should "save sorakuvaukset as requested with given timerange" in {
    doGet("sorakuvaukset", dayBefore, dayAfter, 200)
    verifyLatestContents(Seq(sorakuvausId1.toString, sorakuvausId2.toString, sorakuvausId3.toString), "id")
  }

  it should "fail to create sorakuvaukset transfer file without OPH Pääkäyttäjä role" in {
    doGet("sorakuvaukset", dayBefore, dayAfter, 403, otherRoleSession)
  }

  "Save valintaperusteet" should "save valintaperusteet as requested with given timerange" in {
    doGet("valintaperusteet", None, dayAfter, 200)
    verifyLatestContents(Seq(valintaperusteId1.toString, valintaperusteId2.toString, valintaperusteId3.toString), "id")
  }

  it should "fail to create valintaperusteet transfer file without OPH Pääkäyttäjä role" in {
    doGet("valintaperusteet", dayBefore, dayAfter, 403, otherRoleSession)
  }

  "Save oppilaitokset and osat" should "save oppilaitokset and osat in bulks according to max limit with given timerange" in {
    clearSiirtotiedostoContents()
    doGet("oppilaitoksetJaOsat", dayBefore, dayAfter, 200)
    verifyFirstContents(initialOppilaitosOids ++ Seq(oppilaitosOid1.s,oppilaitosOid2.s, oppilaitosOid3.s, oppilaitoksenOsaOid1.s, oppilaitoksenOsaOid2.s), "oid")
    verifyLatestContents(Seq(oppilaitoksenOsaOid3.s), "oid")
    nbrOfContentItems() should equal(2)
  }

  it should "fail to create oppilaitokset ja osat transfer file without OPH Pääkäyttäjä role" in {
    doGet("oppilaitoksetJaOsat", dayBefore, dayAfter, 403, otherRoleSession)
  }

  "Save ammattinimikkeet" should "save ammattinimikkeet as requested" in {
    doGet("ammattinimikkeet", None, None, 200)
    verifyKeywordContents(ammattinimikkeet)
  }

  "Save asiasanat" should "save asiasanat as requested" in {
    doGet("asiasanat", None, None, 200)
    verifyKeywordContents(asiasanat)
  }

  "Save entities without timerange" should "save entities ok" in {
    doGet("koulutukset", None, None, 200)
    verifyLatestContents(Seq(koulutusOid1, koulutusOid2, koulutusOid3, lukioKoulutusOid, ebKoulutusOid, tarjoajatonKoulutusOid), "oid")
  }

  "Save entities with invalid time definition" should "return error" in {
    get(s"$SiirtotiedostoPath/koulutukset?startTime=puppua", headers = Seq(sessionHeader(ophSession))) {
      status should equal(400)
    }
  }

  "Save entities with future situated starttime" should "return error" in {
    doGet("koulutukset", dayAfter, None, 400)
  }

  "Save entities with illegal timerange" should "return error" in {
    doGet("koulutukset", dayBefore, twoDaysBefore, 400)
  }

  // Ajetaan viimeisenä, koska luo uusia koulutuksia, toteutuksia, hakuja ja hakukohteita, jotka muuten
  // sotkisivat edellisten testien sisältötarkistukset.
  "Save hakukohteet with YOS" should "mark hakukohde kuuluuYosinPiiriin like the hakukohde API does" in {
    val yosKoulutusKoodiUri = "koulutus_201001"
    mockAlakooditResponse(
      yosKoulutusKoodiUri,
      Seq(
        ("kansallinenkoulutusluokitus2016koulutusastetaso1", "kansallinenkoulutusluokitus2016koulutusastetaso1_7", 1, None),
        ("kansallinenkoulutusluokitus2016koulutusastetaso2", "kansallinenkoulutusluokitus2016koulutusastetaso2_72", 1, None)
      ),
      Some(1)
    )
    mockGet(
      getMockPath("organisaatio-service.organisaatio.with.oid", Some(HkiYoOid.s)),
      Map.empty,
      s"""{"oid": "${HkiYoOid.s}", "parentOidPath": "|${RootOrganisaatioOid.s}|", "nimi": {"fi": "Helsingin yliopisto"}, "status": "AKTIIVINEN"}"""
    )
    val startTime = Some(LocalDateTime.now.minusSeconds(1))
    val yosKoulutusOid =
      put(yoKoulutus.copy(koulutuksetKoodiUri = Seq(s"$yosKoulutusKoodiUri#1")), ophSession)
    val yosToteutusOid =
      put(TestData.JulkaistuYoToteutus.copy(koulutusOid = KoulutusOid(yosKoulutusOid)), ophSession)
    val yosHakuOid = put(
      haku.copy(
        kohdejoukkoKoodiUri = Some("haunkohdejoukko_12#1"),
        hakuajat = List(
          Ajanjakso(LocalDateTime.parse("2027-01-07T08:00:00"), Some(LocalDateTime.parse("2027-01-21T15:00:00")))
        )
      ),
      ophSession
    )
    val yosValintaperusteId = put(TestData.YoValintaperuste, ophSession)
    val yosHakukohdeOid = put(
      withValintaperusteenValintakokeet(
        hakukohde.copy(
          toteutusOid = ToteutusOid(yosToteutusOid),
          hakuOid = HakuOid(yosHakuOid),
          valintaperusteId = Some(yosValintaperusteId),
          jarjestyspaikkaOid = Some(HkiYoOid),
          tila = Julkaistu,
          metadata = hakukohde.metadata.map(
            _.copy(koulutuksenAlkamiskausi =
              Some(
                KoulutuksenAlkamiskausi(
                  alkamiskausityyppi = Some(AlkamiskausiJaVuosi),
                  koulutuksenAlkamiskausiKoodiUri = Some("kausi_k#1"),
                  koulutuksenAlkamisvuosi = Some("2027")
                )
              )
            )
          )
        )
      ),
      ophSession
    )

    clearSiirtotiedostoContents()
    doGet("hakukohteet", startTime, dayAfter, 200)
    val raporttiItem = parse(lastSiirtotiedostoContent())
      .asInstanceOf[JArray]
      .arr
      .find(item => (item \ "oid").extract[String] == yosHakukohdeOid)
      .get
    get(s"$HakukohdePath/$yosHakukohdeOid", headers = Seq(sessionHeader(ophSession))) {
      status should equal(200)
      (parse(body) \ "_enrichedData" \ "kuuluuYosinPiiriin").extract[Boolean] should equal(true)
    }
    (raporttiItem \ "enrichedData" \ "kuuluuYosinPiiriin").extract[Boolean] should equal(true)
  }
}
