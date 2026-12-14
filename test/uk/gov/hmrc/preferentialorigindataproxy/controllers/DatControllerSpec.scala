/*
 * Copyright 2026 HM Revenue & Customs
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package uk.gov.hmrc.preferentialorigindataproxy.controllers

import com.mongodb.{MongoWriteException, ServerAddress, WriteError}
import org.apache.pekko.Done
import org.bson.BsonDocument
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.{any, anyInt}
import org.mockito.Mockito.{never, verify, verifyNoInteractions, when}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.scalatestplus.mockito.MockitoSugar
import play.api.http.Status.{BAD_REQUEST, CONFLICT, INTERNAL_SERVER_ERROR, NOT_FOUND, OK}
import play.api.libs.json.Json
import play.api.test.Helpers.{DELETE, GET, PATCH, POST, contentAsJson, defaultAwaitTimeout, status}
import play.api.test.{FakeRequest, Helpers}
import uk.gov.hmrc.preferentialorigindataproxy.models.{DatEnrolment, DatGenerator}
import uk.gov.hmrc.preferentialorigindataproxy.repositories.DatEnrolmentRepository

import java.time.{Clock, Instant, ZoneOffset}
import java.util.Collections
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

class DatControllerSpec extends AnyWordSpec with Matchers with MockitoSugar {

  private val fixedInstant          = Instant.parse("2026-01-01T12:00:00Z")
  private val fixedClock            = Clock.fixed(fixedInstant, ZoneOffset.UTC)
  private val getRequest            = FakeRequest(GET, "/dat/AE")
  private val createRequest         = FakeRequest(POST, "/dat/AE")
  private val duplicateKeyErrorCode = 11000

  private def createControllerWith(result: Future[Done]): (DatController, DatEnrolmentRepository) = {
    val repository = mock[DatEnrolmentRepository]
    when(repository.create(any(classOf[DatEnrolment]))).thenReturn(result)
    (new DatController(Helpers.stubControllerComponents(), repository, fixedClock), repository)
  }

  private val deleteRequest = FakeRequest(DELETE, "/dat/AE")

  private def deleteControllerWith(result: Future[Boolean]): DatController = {
    val repository = mock[DatEnrolmentRepository]
    when(repository.deleteByCountry("AE")).thenReturn(result)
    new DatController(Helpers.stubControllerComponents(), repository, fixedClock)
  }

  private val patchRequest = FakeRequest(PATCH, "/dat/AE")

  private def enrolmentWithAttempts(attemptCount: Int): DatEnrolment =
    DatEnrolment("AE", "AC-AE-ABC-123", attemptCount, fixedInstant)

  private def incrementControllerWith(
    incrementResult: Future[Option[DatEnrolment]],
    deleteResult: Future[Boolean] = Future.successful(true)
  ): (DatController, DatEnrolmentRepository) = {
    val repository = mock[DatEnrolmentRepository]
    when(repository.incrementAttemptCount("AE")).thenReturn(incrementResult)
    when(repository.deleteIfAttemptsExhausted("AE", "AC-AE-ABC-123", 3)).thenReturn(deleteResult)
    (new DatController(Helpers.stubControllerComponents(), repository, fixedClock), repository)
  }

  private def getControllerWith(result: Future[Option[DatEnrolment]]): DatController = {
    val repository = mock[DatEnrolmentRepository]
    when(repository.findByCountry("AE")).thenReturn(result)
    new DatController(Helpers.stubControllerComponents(), repository, fixedClock)
  }

  "GET /dat/:country" should {
    "return the DAT record when it exists" in {
      val dat       = DatGenerator.generate("AE")
      val enrolment = DatEnrolment("AE", dat, 2, fixedInstant)
      val result    = getControllerWith(Future.successful(Some(enrolment))).get("AE")(getRequest)

      status(result)        shouldBe OK
      contentAsJson(result) shouldBe Json.obj(
        "country"      -> "AE",
        "dat"          -> dat,
        "attemptCount" -> 2
      )
    }

    "return 404 when no DAT exists for the country" in {
      val result = getControllerWith(Future.successful(None)).get("AE")(getRequest)

      status(result) shouldBe NOT_FOUND
    }

    "return 500 with the database failure reason" in {
      val result = getControllerWith(Future.failed(new RuntimeException("mongo unavailable"))).get("AE")(getRequest)

      status(result)        shouldBe INTERNAL_SERVER_ERROR
      contentAsJson(result) shouldBe Json.obj(
        "code"    -> "INTERNAL_SERVER_ERROR",
        "message" -> "Failed to retrieve DAT for country AE",
        "reason"  -> "mongo unavailable"
      )
    }
  }

  "POST /dat/:country" should {
    "return the created DAT and save the creation time for 15 day expiry" in {
      val (controller, repository) = createControllerWith(Future.successful(Done))

      val result = controller.create("AE")(createRequest)

      status(result) shouldBe OK
      val response = contentAsJson(result)
      (response \ "country").as[String]   shouldBe "AE"
      (response \ "dat").as[String]         should fullyMatch regex "AC-AE-[0-9A-HJKMNP-TV-Z]{3}-[0-9A-HJKMNP-TV-Z]{3}"
      (response \ "attemptCount").as[Int] shouldBe 0

      val enrolmentCaptor = ArgumentCaptor.forClass(classOf[DatEnrolment])
      verify(repository).create(enrolmentCaptor.capture())
      enrolmentCaptor.getValue.country      shouldBe "AE"
      enrolmentCaptor.getValue.attemptCount shouldBe 0
      enrolmentCaptor.getValue.createdAt    shouldBe fixedInstant
    }

    "return 400 without creating a DAT for an unsupported country" in {
      val (controller, repository) = createControllerWith(Future.successful(Done))

      val result = controller.create("GB")(createRequest)

      status(result) shouldBe BAD_REQUEST
      verifyNoInteractions(repository)
    }

    "accept all six supported countries" in {
      Seq("SA", "AE", "QA", "OM", "KW", "BH").foreach { country =>
        val (controller, _) = createControllerWith(Future.successful(Done))

        status(controller.create(country)(FakeRequest(POST, s"/dat/$country"))) shouldBe OK
      }
    }

    "return 409 when a DAT already exists for the country" in {
      val duplicateKey    = new MongoWriteException(
        new WriteError(duplicateKeyErrorCode, "duplicate key", new BsonDocument()),
        new ServerAddress(),
        Collections.emptyList[String]()
      )
      val (controller, _) = createControllerWith(Future.failed(duplicateKey))

      val result = controller.create("AE")(createRequest)

      status(result)        shouldBe CONFLICT
      contentAsJson(result) shouldBe Json.obj(
        "code"    -> "DAT_EXISTS",
        "message" -> "A DAT already exists for AE"
      )
    }

    "return 500 with the database failure reason" in {
      val (controller, _) = createControllerWith(Future.failed(new RuntimeException("mongo unavailable")))

      val result = controller.create("AE")(createRequest)

      status(result)        shouldBe INTERNAL_SERVER_ERROR
      contentAsJson(result) shouldBe Json.obj(
        "code"    -> "INTERNAL_SERVER_ERROR",
        "message" -> "Failed to create DAT for country AE",
        "reason"  -> "mongo unavailable"
      )
    }
  }

  "DELETE /dat/:country" should {
    "return 200 when the DAT is deleted" in {
      val result = deleteControllerWith(Future.successful(true)).delete("AE")(deleteRequest)

      status(result) shouldBe OK
    }

    "return 404 when no DAT exists for the country" in {
      val result = deleteControllerWith(Future.successful(false)).delete("AE")(deleteRequest)

      status(result) shouldBe NOT_FOUND
    }

    "return 500 with the database failure reason" in {
      val result =
        deleteControllerWith(Future.failed(new RuntimeException("mongo unavailable"))).delete("AE")(deleteRequest)

      status(result)        shouldBe INTERNAL_SERVER_ERROR
      contentAsJson(result) shouldBe Json.obj(
        "code"    -> "INTERNAL_SERVER_ERROR",
        "message" -> "Failed to delete DAT for country AE",
        "reason"  -> "mongo unavailable"
      )
    }
  }

  "PATCH /dat/:country" should {
    "return 200 with the new attempt count without deleting the DAT when below the limit" in {
      val (controller, repository) = incrementControllerWith(Future.successful(Some(enrolmentWithAttempts(2))))

      val result = controller.incrementAttemptCount("AE")(patchRequest)

      status(result)        shouldBe OK
      contentAsJson(result) shouldBe Json.obj("country" -> "AE", "attemptCount" -> 2)
      verify(repository, never()).deleteIfAttemptsExhausted(any(classOf[String]), any(classOf[String]), anyInt())
    }

    "return 200 and delete the DAT when the attempt count reaches 3" in {
      val (controller, repository) = incrementControllerWith(Future.successful(Some(enrolmentWithAttempts(3))))

      val result = controller.incrementAttemptCount("AE")(patchRequest)

      status(result)        shouldBe OK
      contentAsJson(result) shouldBe Json.obj("country" -> "AE", "attemptCount" -> 3)
      verify(repository).deleteIfAttemptsExhausted("AE", "AC-AE-ABC-123", 3)
    }

    "return 200 and try to delete the DAT again when the attempt count is already above 3" in {
      val repository = mock[DatEnrolmentRepository]
      when(repository.incrementAttemptCount("AE")).thenReturn(Future.successful(Some(enrolmentWithAttempts(4))))
      when(repository.deleteIfAttemptsExhausted("AE", "AC-AE-ABC-123", 3)).thenReturn(Future.successful(false))
      val controller = new DatController(Helpers.stubControllerComponents(), repository, fixedClock)

      val result = controller.incrementAttemptCount("AE")(patchRequest)

      status(result)        shouldBe OK
      contentAsJson(result) shouldBe Json.obj("country" -> "AE", "attemptCount" -> 4)
      verify(repository).deleteIfAttemptsExhausted("AE", "AC-AE-ABC-123", 3)
    }

    "return 404 when no DAT exists for the country" in {
      val (controller, repository) = incrementControllerWith(Future.successful(None))

      val result = controller.incrementAttemptCount("AE")(patchRequest)

      status(result) shouldBe NOT_FOUND
      verify(repository, never()).deleteIfAttemptsExhausted(any(classOf[String]), any(classOf[String]), anyInt())
    }

    "return 500 with the database failure reason when the increment fails" in {
      val (controller, _) = incrementControllerWith(Future.failed(new RuntimeException("mongo unavailable")))

      val result = controller.incrementAttemptCount("AE")(patchRequest)

      status(result)        shouldBe INTERNAL_SERVER_ERROR
      contentAsJson(result) shouldBe Json.obj(
        "code"    -> "INTERNAL_SERVER_ERROR",
        "message" -> "Failed to increment DAT attempt count for country AE",
        "reason"  -> "mongo unavailable"
      )
    }

    "return 500 with the database failure reason when deleting the exhausted DAT fails" in {
      val (controller, _) = incrementControllerWith(
        Future.successful(Some(enrolmentWithAttempts(3))),
        Future.failed(new RuntimeException("delete failed"))
      )

      val result = controller.incrementAttemptCount("AE")(patchRequest)

      status(result)        shouldBe INTERNAL_SERVER_ERROR
      contentAsJson(result) shouldBe Json.obj(
        "code"    -> "INTERNAL_SERVER_ERROR",
        "message" -> "Failed to increment DAT attempt count for country AE",
        "reason"  -> "delete failed"
      )
    }
  }
}
