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

package uk.gov.hmrc.preferentialorigindataproxy.repositories

import org.apache.pekko.Done
import org.bson.BsonDocument
import org.mongodb.scala.model.{Filters, FindOneAndUpdateOptions, IndexModel, IndexOptions, Indexes, ReturnDocument, Updates}
import uk.gov.hmrc.mongo.MongoComponent
import uk.gov.hmrc.mongo.play.json.PlayMongoRepository
import uk.gov.hmrc.preferentialorigindataproxy.models.DatEnrolment

import java.util.concurrent.TimeUnit
import javax.inject.{Inject, Singleton}
import scala.concurrent.{ExecutionContext, Future}

@Singleton
class DatEnrolmentRepository @Inject() (
  mongoComponent: MongoComponent
)(implicit ec: ExecutionContext)
    extends PlayMongoRepository[DatEnrolment](
      mongoComponent = mongoComponent,
      collectionName = "dat_enrolments",
      domainFormat = DatEnrolment.format,
      indexes = Seq(
        IndexModel(
          Indexes.ascending("country"),
          IndexOptions().name("country_unique").unique(true)
        ),
        IndexModel(
          Indexes.ascending("createdAt"),
          IndexOptions()
            .name("created_at_ttl")
            .expireAfter(15L, TimeUnit.DAYS)
        )
      ),
      optSchema = Some(
        BsonDocument.parse(
          """{
            |  "bsonType": "object",
            |  "required": ["country", "dat", "attemptCount", "createdAt"],
            |  "properties": {
            |    "country": { "bsonType": "string" },
            |    "dat": { "bsonType": "string", "pattern": "^AC-[A-Z]{2}-[0-9A-HJKMNP-TV-Z]{3}-[0-9A-HJKMNP-TV-Z]{3}$" },
            |    "attemptCount": { "bsonType": "int" },
            |    "createdAt": { "bsonType": "date" }
            |  }
            |}""".stripMargin
        )
      )
    ) {
  def create(enrolment: DatEnrolment): Future[Done] =
    collection
      .insertOne(enrolment)
      .toFuture()
      .map(_ => Done)

  override lazy val requiresTtlIndex = false

  def deleteByCountry(country: String): Future[Boolean] =
    collection
      .deleteOne(Filters.equal("country", country))
      .head()
      .map(_.getDeletedCount > 0)

  def incrementAttemptCount(country: String): Future[Option[DatEnrolment]] =
    collection
      .findOneAndUpdate(
        Filters.equal("country", country),
        Updates.inc("attemptCount", 1),
        FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER)
      )
      .headOption()

  def deleteIfAttemptsExhausted(country: String, dat: String, maxAttempts: Int): Future[Boolean] =
    collection
      .deleteOne(
        Filters.and(
          Filters.equal("country", country),
          Filters.equal("dat", dat),
          Filters.gte("attemptCount", maxAttempts)
        )
      )
      .head()
      .map(_.getDeletedCount > 0)
}
