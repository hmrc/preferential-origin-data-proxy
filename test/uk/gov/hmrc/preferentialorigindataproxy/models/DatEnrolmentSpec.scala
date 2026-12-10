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

package uk.gov.hmrc.preferentialorigindataproxy.models

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import play.api.libs.json.Json

import java.time.Instant
import scala.util.Random

class DatEnrolmentSpec extends AnyWordSpec with Matchers {

  private val crockfordBase32 = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

  private def randomDat: String =
    s"AC-GB-$randomSegment-$randomSegment"

  private def randomSegment: String =
    Iterator.fill(3)(crockfordBase32(Random.nextInt(crockfordBase32.length))).mkString

  "DatEnrolment format" should {
    "serialize and deserialize the database schema" in {
      val dat       = randomDat
      val enrolment = DatEnrolment("GB", dat, 2, Instant.parse("2026-01-01T00:00:00Z"))

      Json.toJson(enrolment)                  shouldBe Json.obj(
        "country"      -> "GB",
        "dat"          -> dat,
        "attemptCount" -> 2,
        "createdAt"    -> Json.obj("$date" -> Json.obj("$numberLong" -> "1767225600000"))
      )
      Json.toJson(enrolment).as[DatEnrolment] shouldBe enrolment
    }

    "reject DATs that do not match the activation code format" in {
      val invalidEnrolment = Json.obj(
        "country"      -> "GB",
        "dat"          -> randomDat.replace("-", ""),
        "attemptCount" -> 2,
        "createdAt"    -> Json.obj("$date" -> Json.obj("$numberLong" -> "1767225600000"))
      )

      Json.fromJson[DatEnrolment](invalidEnrolment).isError shouldBe true
    }
  }
}
