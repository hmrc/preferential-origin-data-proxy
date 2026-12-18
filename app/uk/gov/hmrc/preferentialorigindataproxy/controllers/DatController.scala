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

import com.mongodb.MongoWriteException
import play.api.Logging
import play.api.libs.json.Json
import play.api.mvc.{Action, AnyContent, ControllerComponents}
import uk.gov.hmrc.play.bootstrap.backend.controller.BackendController
import uk.gov.hmrc.preferentialorigindataproxy.models.{DatEnrolment, DatGenerator}
import uk.gov.hmrc.preferentialorigindataproxy.repositories.DatEnrolmentRepository
import java.time.Clock
import javax.inject.{Inject, Singleton}
import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

@Singleton
class DatController @Inject() (
  cc: ControllerComponents,
  repository: DatEnrolmentRepository,
  clock: Clock
)(implicit ec: ExecutionContext)
    extends BackendController(cc)
    with Logging:

  private val supportedCountries    = Set("SA", "AE", "QA", "OM", "KW", "BH")
  private val duplicateKeyErrorCode = 11000
  private val maxAttempts           = 3

  def get(country: String): Action[AnyContent] =
    Action.async { _ =>
      repository
        .findByCountry(country)
        .map {
          case Some(enrolment) =>
            Ok(
              Json.obj(
                "country"      -> enrolment.country,
                "dat"          -> enrolment.dat,
                "attemptCount" -> enrolment.attemptCount
              )
            )
          case None            => NotFound
        }
        .recover { case NonFatal(error) =>
          val reason = Option(error.getMessage).getOrElse("Database request failed")
          logger.error(s"Failed to retrieve DAT for country $country: $reason", error)
          InternalServerError(
            Json.obj(
              "code"    -> "INTERNAL_SERVER_ERROR",
              "message" -> s"Failed to retrieve DAT for country $country",
              "reason"  -> reason
            )
          )
        }
    }

  def create(country: String): Action[AnyContent] =
    Action.async { _ =>
      if (!supportedCountries.contains(country)) {
        logger.warn(s"Cannot create DAT for unsupported country: $country")
        Future.successful(
          BadRequest(Json.obj("code" -> "INVALID_COUNTRY", "message" -> s"Unsupported country: $country"))
        )
      } else {
        val enrolment = DatEnrolment(
          country = country,
          dat = DatGenerator.generate(country),
          attemptCount = 0,
          createdAt = clock.instant()
        )

        repository
          .create(enrolment)
          .map { _ =>
            Ok(
              Json.obj(
                "country"      -> enrolment.country,
                "dat"          -> enrolment.dat,
                "attemptCount" -> enrolment.attemptCount
              )
            )
          }
          .recover {
            case error: MongoWriteException if error.getCode == duplicateKeyErrorCode =>
              logger.warn(s"Cannot create DAT: one already exists for country $country")
              Conflict(Json.obj("code" -> "DAT_EXISTS", "message" -> s"A DAT already exists for $country"))
            case NonFatal(error)                                                      =>
              val reason = Option(error.getMessage).getOrElse("Database request failed")
              logger.error(s"Failed to create DAT for country $country: $reason", error)
              InternalServerError(
                Json.obj(
                  "code"    -> "INTERNAL_SERVER_ERROR",
                  "message" -> s"Failed to create DAT for country $country",
                  "reason"  -> reason
                )
              )
          }
      }
    }

  def delete(country: String): Action[AnyContent] =
    Action.async { _ =>
      repository
        .deleteByCountry(country)
        .map {
          case true  => Ok
          case false => NotFound
        }
        .recover { case NonFatal(error) =>
          val reason = Option(error.getMessage).getOrElse("Database request failed")
          logger.error(s"Failed to delete DAT for country $country: $reason", error)
          InternalServerError(
            Json.obj(
              "code"    -> "INTERNAL_SERVER_ERROR",
              "message" -> s"Failed to delete DAT for country $country",
              "reason"  -> reason
            )
          )
        }
    }

  def incrementAttemptCount(country: String): Action[AnyContent] =
    Action.async { _ =>
      repository
        .incrementAttemptCount(country)
        .flatMap {
          case None                                                     => Future.successful(NotFound)
          case Some(enrolment) if enrolment.attemptCount >= maxAttempts =>
            logger.info(s"DAT for country $country reached $maxAttempts attempts and will be deleted")
            repository
              .deleteIfAttemptsExhausted(enrolment.country, enrolment.dat, maxAttempts)
              .map(_ => attemptCountResponse(enrolment))
          case Some(enrolment)                                          =>
            Future.successful(attemptCountResponse(enrolment))
        }
        .recover { case NonFatal(error) =>
          val reason = Option(error.getMessage).getOrElse("Database request failed")
          logger.error(s"Failed to increment DAT attempt count for country $country: $reason", error)
          InternalServerError(
            Json.obj(
              "code"    -> "INTERNAL_SERVER_ERROR",
              "message" -> s"Failed to increment DAT attempt count for country $country",
              "reason"  -> reason
            )
          )
        }
    }

  private def attemptCountResponse(enrolment: DatEnrolment) =
    Ok(Json.obj("country" -> enrolment.country, "attemptCount" -> enrolment.attemptCount))
