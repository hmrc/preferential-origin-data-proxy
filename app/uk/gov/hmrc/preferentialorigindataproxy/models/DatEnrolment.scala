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

import play.api.libs.json.{JsError, JsPath, JsSuccess, Json, JsonValidationError, OFormat, Reads}
import uk.gov.hmrc.mongo.play.json.formats.MongoJavatimeFormats.Implicits._

import java.time.Instant

final case class DatEnrolment(country: String, dat: String, attemptCount: Int, createdAt: Instant)

object DatEnrolment {
  private val datPattern = "AC-[A-Z]{2}-[0-9A-HJKMNP-TV-Z]{3}-[0-9A-HJKMNP-TV-Z]{3}".r
  private val baseFormat =
    Json.format[DatEnrolment]

  implicit val format: OFormat[DatEnrolment] = OFormat(
    Reads { json =>
      baseFormat.reads(json).flatMap { enrolment =>
        if (datPattern.matches(enrolment.dat)) JsSuccess(enrolment)
        else JsError(JsPath \ "dat", JsonValidationError("error.invalid"))
      }
    },
    baseFormat
  )
}
