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

import java.security.SecureRandom

object DatGenerator {
  private val alphabet = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
  private val random   = new SecureRandom()

  def generate(country: String): String =
    val suffix = Iterator.fill(6)(alphabet.charAt(random.nextInt(alphabet.length))).mkString
    s"AC-$country-${suffix.take(3)}-${suffix.drop(3)}"
}
