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

import org.mockito.Mockito.when
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.scalatestplus.mockito.MockitoSugar
import play.api.http.Status.{INTERNAL_SERVER_ERROR, NOT_FOUND, OK}
import play.api.libs.json.Json
import play.api.test.Helpers.{DELETE, contentAsJson, contentAsString, defaultAwaitTimeout, status}
import play.api.test.{FakeRequest, Helpers}
import uk.gov.hmrc.preferentialorigindataproxy.repositories.DatEnrolmentRepository

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

class DatEnrolmentControllerSpec extends AnyWordSpec with Matchers with MockitoSugar {

  private def controllerWithMockRepoReturning(result: Future[Boolean]): DatEnrolmentController = {
    val repository = mock[DatEnrolmentRepository]
    when(repository.deleteByCountry("GB")).thenReturn(result)
    new DatEnrolmentController(Helpers.stubControllerComponents(), repository)
  }

  private val request = FakeRequest(DELETE, "/dat/GB")

  "DELETE /dat/:country" should {

    "return 200 when the DAT is deleted" in {
      val result = controllerWithMockRepoReturning(Future.successful(true)).delete("GB")(request)

      status(result) shouldBe OK
    }

    "return 404 when no DAT exists for the country" in {
      val result = controllerWithMockRepoReturning(Future.successful(false)).delete("GB")(request)

      status(result) shouldBe NOT_FOUND
    }

    "return 500 with the failure reason when the repository fails" in {
      val result = controllerWithMockRepoReturning(Future.failed(new RuntimeException("mongo unavailable"))).delete("GB")(request)

      status(result) shouldBe INTERNAL_SERVER_ERROR
      contentAsJson(result) shouldBe Json.obj(
        "message" -> "Failed to delete DAT for country GB",
        "reason"  -> "mongo unavailable"
      )
    }
  }
}
