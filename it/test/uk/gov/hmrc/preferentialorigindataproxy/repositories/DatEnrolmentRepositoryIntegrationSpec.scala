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

import com.mongodb.MongoWriteException
import org.apache.pekko.Done
import org.mongodb.scala.ObservableFuture
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import uk.gov.hmrc.mongo.test.DefaultPlayMongoRepositorySupport
import uk.gov.hmrc.preferentialorigindataproxy.models.{DatEnrolment, DatGenerator}

import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit
import scala.concurrent.ExecutionContext.Implicits.global

class DatEnrolmentRepositoryIntegrationSpec
    extends AnyWordSpec
    with Matchers
    with DefaultPlayMongoRepositorySupport[DatEnrolment] {

  override protected val repository: DatEnrolmentRepository =
    new DatEnrolmentRepository(mongoComponent)

  private val enrolment =
    DatEnrolment("AE", DatGenerator.generate("AE"), 0, Instant.now().truncatedTo(ChronoUnit.MILLIS))

  "DatEnrolmentRepository create" should {
    "persist created DAT enrolments" in {
      repository.create(enrolment).futureValue shouldBe Done

      findAll().futureValue shouldBe Seq(enrolment)
    }

    "enforce one DAT per country" in {
      repository.create(enrolment).futureValue shouldBe Done
      val anotherDatForSameCountry = enrolment.copy(dat = DatGenerator.generate("AE"))

      val error = repository.create(anotherDatForSameCountry).failed.futureValue

      error shouldBe a[MongoWriteException]
    }

    "create a 15 day TTL index on createdAt and a unique index on country" in {
      val indexes = repository.collection.listIndexes().toFuture().futureValue

      val expiryIndex = indexes.find(_.get("name").exists(_.asString().getValue == "created_at_ttl"))
      expiryIndex shouldBe defined
      expiryIndex.get.get("expireAfterSeconds").map(_.asNumber().longValue()) shouldBe Some(TimeUnit.DAYS.toSeconds(15L))
      expiryIndex.get.get("key").map(_.asDocument().get("createdAt").asNumber().intValue()) shouldBe Some(1)

      val countryIndex = indexes.find(_.get("name").exists(_.asString().getValue == "country_unique"))
      countryIndex shouldBe defined
      countryIndex.get.get("unique").map(_.asBoolean().getValue) shouldBe Some(true)
    }

    "allow a new DAT to be created for a country after its DAT is deleted" in {
      repository.create(enrolment).futureValue shouldBe Done
      repository.deleteByCountry("AE").futureValue shouldBe true
      val replacement = enrolment.copy(dat = DatGenerator.generate("AE"))

      repository.create(replacement).futureValue shouldBe Done

      findAll().futureValue shouldBe Seq(replacement)
    }
  }

  "DatEnrolmentRepository delete" should {
    "delete the DAT for a country and return true" in {
      repository.create(enrolment).futureValue shouldBe Done

      repository.deleteByCountry("AE").futureValue shouldBe true

      findAll().futureValue shouldBe empty
    }

    "only delete the DAT for the given country" in {
      val otherEnrolment =
        DatEnrolment("GB", DatGenerator.generate("GB"), 0, Instant.now().truncatedTo(ChronoUnit.MILLIS))
      repository.create(enrolment).futureValue shouldBe Done
      repository.create(otherEnrolment).futureValue shouldBe Done

      repository.deleteByCountry("AE").futureValue shouldBe true

      findAll().futureValue shouldBe Seq(otherEnrolment)
    }

    "return false when there is no DAT for the given country" in {
      repository.create(enrolment).futureValue shouldBe Done

      repository.deleteByCountry("GB").futureValue shouldBe false

      findAll().futureValue shouldBe Seq(enrolment)
    }
  }

  "DatEnrolmentRepository incrementAttemptCount" should {
    "increment the attempt count and return the updated enrolment" in {
      repository.create(enrolment).futureValue shouldBe Done

      repository.incrementAttemptCount("AE").futureValue shouldBe Some(enrolment.copy(attemptCount = 1))

      findAll().futureValue shouldBe Seq(enrolment.copy(attemptCount = 1))
    }

    "accumulate repeated increments" in {
      repository.create(enrolment).futureValue shouldBe Done

      (1 to 3).foreach { expected =>
        repository.incrementAttemptCount("AE").futureValue.map(_.attemptCount) shouldBe Some(expected)
      }

      findAll().futureValue.map(_.attemptCount) shouldBe Seq(3)
    }

    "return None when there is no DAT for the given country" in {
      repository.incrementAttemptCount("AE").futureValue shouldBe None
    }

    "only increment the DAT for the given country" in {
      val otherEnrolment =
        DatEnrolment("GB", DatGenerator.generate("GB"), 0, Instant.now().truncatedTo(ChronoUnit.MILLIS))
      repository.create(enrolment).futureValue shouldBe Done
      repository.create(otherEnrolment).futureValue shouldBe Done

      repository.incrementAttemptCount("AE").futureValue shouldBe defined

      findAll().futureValue should contain theSameElementsAs Seq(enrolment.copy(attemptCount = 1), otherEnrolment)
    }
  }

  "DatEnrolmentRepository deleteIfAttemptsExhausted" should {
    "delete the DAT and return true when the attempt count has reached the limit" in {
      repository.create(enrolment.copy(attemptCount = 3)).futureValue shouldBe Done

      repository.deleteIfAttemptsExhausted("AE", enrolment.dat, 3).futureValue shouldBe true

      findAll().futureValue shouldBe empty
    }

    "delete the DAT when the attempt count is above the limit" in {
      repository.create(enrolment.copy(attemptCount = 4)).futureValue shouldBe Done

      repository.deleteIfAttemptsExhausted("AE", enrolment.dat, 3).futureValue shouldBe true

      findAll().futureValue shouldBe empty
    }

    "keep the DAT and return false when the attempt count is below the limit" in {
      val belowLimit = enrolment.copy(attemptCount = 2)
      repository.create(belowLimit).futureValue shouldBe Done

      repository.deleteIfAttemptsExhausted("AE", enrolment.dat, 3).futureValue shouldBe false

      findAll().futureValue shouldBe Seq(belowLimit)
    }

    "keep a replacement DAT for the same country and return false" in {
      val otherDat    = Iterator.continually(DatGenerator.generate("AE")).find(_ != enrolment.dat).get
      val replacement = enrolment.copy(dat = otherDat, attemptCount = 3)
      repository.create(replacement).futureValue shouldBe Done

      repository.deleteIfAttemptsExhausted("AE", enrolment.dat, 3).futureValue shouldBe false

      findAll().futureValue shouldBe Seq(replacement)
    }

    "only delete the DAT for the given country" in {
      val otherEnrolment =
        DatEnrolment("GB", DatGenerator.generate("GB"), 3, Instant.now().truncatedTo(ChronoUnit.MILLIS))
      repository.create(enrolment.copy(attemptCount = 3)).futureValue shouldBe Done
      repository.create(otherEnrolment).futureValue shouldBe Done

      repository.deleteIfAttemptsExhausted("AE", enrolment.dat, 3).futureValue shouldBe true

      findAll().futureValue shouldBe Seq(otherEnrolment)
    }

    "return false when there is no DAT for the given country" in {
      repository.deleteIfAttemptsExhausted("AE", enrolment.dat, 3).futureValue shouldBe false
    }

    "be idempotent when called again after the DAT has been deleted" in {
      repository.create(enrolment.copy(attemptCount = 3)).futureValue shouldBe Done

      repository.deleteIfAttemptsExhausted("AE", enrolment.dat, 3).futureValue shouldBe true
      repository.deleteIfAttemptsExhausted("AE", enrolment.dat, 3).futureValue shouldBe false
    }
  }

  "DatEnrolmentRepository find" should {
    "return the DAT for the requested country" in {
      repository.create(enrolment).futureValue shouldBe Done

      repository.findByCountry("AE").futureValue shouldBe Some(enrolment)
    }

    "return None when no DAT exists for the requested country" in {
      repository.findByCountry("AE").futureValue shouldBe None
    }
  }
}
