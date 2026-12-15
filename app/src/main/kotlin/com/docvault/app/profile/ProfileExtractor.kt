package com.docvault.app.profile

import com.docvault.app.data.DocCategory
import com.docvault.app.data.DocumentItem

data class ExtractedProfileCandidate(
  val fieldKey: String,
  val label: String,
  val value: String,
  val category: ProfileCategory,
  val sourceDocId: String,
  val sourceDocTitle: String,
  val isSensitive: Boolean,
  val priority: Int,
)

object ProfileExtractor {

  private val mrzLine1Regex = Regex("P<[A-Z]{3}([A-Z]+(?:<[A-Z]+)*)<<([A-Z<]+)")
  private val mrzLine2Regex = Regex("([A-Z0-9]{7,9})<?[0-9]([A-Z]{3})(\\d{6})[0-9]([MFX<])(\\d{6})")
  private val panRegex = Regex("\\b([A-Z]{5}[0-9]{4}[A-Z])\\b")
  private val aadhaarRegex = Regex("\\b(\\d{4}\\s?\\d{4}\\s?\\d{4})\\b")
  private val vidRegex = Regex("(?:VID|Virtual\\s*ID)[:\\s-]*(\\d{4}\\s?\\d{4}\\s?\\d{4}\\s?\\d{4})", RegexOption.IGNORE_CASE)
  private val passportNoRegex = Regex("\\b([A-Z][0-9]{7})\\b")
  private val emailRegex = Regex("\\b([A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,})\\b")
  private val phoneRegex = Regex("(?:\\+91[\\s-]?)?([6-9]\\d{9})\\b")
  private val dobLabeledRegex = Regex("(?:Date\\s*of\\s*Birth|DOB|Birth\\s*Date)\\s*[:\\-]?\\s*(\\d{2}[/-]\\d{2}[/-]\\d{4})", RegexOption.IGNORE_CASE)
  private val ifscRegex = Regex("\\b([A-Z]{4}0[A-Z0-9]{6})\\b")
  private val githubRegex = Regex("(?:https?://)?(?:www\\.)?(github\\.com/[A-Za-z0-9_-]+)", RegexOption.IGNORE_CASE)
  private val linkedinRegex = Regex("(?:https?://)?(?:www\\.)?(linkedin\\.com/in/[A-Za-z0-9_-]+)", RegexOption.IGNORE_CASE)
  private val ieltsOverallRegex = Regex("(?:Overall\\s*(?:Band\\s*Score)?|Band\\s*Score)\\s*[:\\-]?\\s*([4-9](?:\\.0|\\.5)?)", RegexOption.IGNORE_CASE)
  private val ieltsTrfRegex = Regex("(?:TRF\\s*(?:Number|No\\.?)|Test\\s*Report\\s*Form\\s*Number)\\s*[:\\-]?\\s*([A-Z0-9]{10,20})", RegexOption.IGNORE_CASE)
  private val cgpaRegex = Regex("(?:CGPA|GPA)\\s*[:\\-]?\\s*(\\d{1,2}\\.\\d{1,2})", RegexOption.IGNORE_CASE)
  private val apsRefRegex = Regex("(?:Certificate\\s*No\\.?|APS[- ]?(?:No|ID|Ref)|Reference\\s*No\\.?)\\s*[:\\-]?\\s*([A-Z0-9/-]{5,20})", RegexOption.IGNORE_CASE)
  private val policyRegex = Regex("(?:Policy\\s*(?:No\\.?|Number)|Certificate\\s*No\\.?)\\s*[:\\-]?\\s*([A-Z0-9/-]{6,24})", RegexOption.IGNORE_CASE)
  private val pinCodeRegex = Regex("\\b[1-9]\\d{5}\\b")

  fun extractFromDocuments(documents: List<DocumentItem>): List<ExtractedProfileCandidate> {
    val bestByKey = linkedMapOf<String, ExtractedProfileCandidate>()

    fun offer(candidate: ExtractedProfileCandidate) {
      val cleanValue = candidate.value.trim()
      if (cleanValue.isBlank()) return
      val existing = bestByKey[candidate.fieldKey]
      if (existing == null || candidate.priority > existing.priority) {
        bestByKey[candidate.fieldKey] = candidate.copy(value = cleanValue)
      }
    }

    for (doc in documents) {
      val text = doc.extractedText
      val titleLower = doc.title.lowercase()
      val tagsLower = doc.tags.map { it.name.lowercase() }.toSet()
      val combined = listOf(doc.title, doc.notes, text).joinToString("\n")

      val isPassport = "passport" in titleLower || "passport" in tagsLower || text.contains("P<", ignoreCase = true)
      val isPan = "pan" in titleLower || "pan" in tagsLower || text.contains("Permanent Account Number", ignoreCase = true)
      val isAadhaar = "aadhaar" in titleLower || "adhaar" in titleLower || "aadhaar" in tagsLower || text.contains("UIDAI", ignoreCase = true)
      val isIelts = "ielts" in titleLower || text.contains("IELTS", ignoreCase = true)
      val isAps = Regex("\\baps\\b", RegexOption.IGNORE_CASE).containsMatchIn(doc.title) || text.contains("Akademische", ignoreCase = true)
      val isPortfolio = "portfolio" in titleLower || "resume" in titleLower || "cv" in titleLower || doc.category == DocCategory.WORK
      val isInsurance = "insurance" in titleLower || "insurance" in tagsLower

      // 1) Passport MRZ (highest reliability for Name, Passport No, DOB, Gender, Expiry, Nationality)
      if (isPassport) {
        val mrzLines = text.lines().map { it.replace(" ", "").uppercase() }
        val normalizedMrz = mrzLines.joinToString("\n")
        mrzLine1Regex.find(normalizedMrz)?.let { m ->
          val surname = m.groupValues[1].replace('<', ' ').trim()
          val given = m.groupValues[2].replace('<', ' ').trim()
          val fullName = listOf(given, surname).filter { it.isNotBlank() }.joinToString(" ")
          if (fullName.length >= 4) {
            offer(
              ExtractedProfileCandidate(
                fieldKey = "full_name",
                label = "Full Name",
                value = titleCaseName(fullName),
                category = ProfileCategory.PERSONAL,
                sourceDocId = doc.id,
                sourceDocTitle = doc.title,
                isSensitive = false,
                priority = 100,
              ),
            )
          }
        }
        mrzLine2Regex.find(normalizedMrz)?.let { m ->
          val pNum = m.groupValues[1].replace("<", "")
          val nat = m.groupValues[2]
          val dobRaw = m.groupValues[3]
          val genderRaw = m.groupValues[4]
          val expRaw = m.groupValues[5]

          if (pNum.length >= 7) {
            offer(
              ExtractedProfileCandidate(
                fieldKey = "passport_number",
                label = "Passport Number",
                value = pNum,
                category = ProfileCategory.GOVERNMENT_IDS,
                sourceDocId = doc.id,
                sourceDocTitle = doc.title,
                isSensitive = true,
                priority = 100,
              ),
            )
          }
          formatMrzDate(dobRaw, isExpiry = false)?.let { dob ->
            offer(
              ExtractedProfileCandidate(
                fieldKey = "dob",
                label = "Date of Birth",
                value = dob,
                category = ProfileCategory.PERSONAL,
                sourceDocId = doc.id,
                sourceDocTitle = doc.title,
                isSensitive = false,
                priority = 100,
              ),
            )
          }
          formatMrzDate(expRaw, isExpiry = true)?.let { exp ->
            offer(
              ExtractedProfileCandidate(
                fieldKey = "passport_expiry",
                label = "Passport Expiry",
                value = exp,
                category = ProfileCategory.GOVERNMENT_IDS,
                sourceDocId = doc.id,
                sourceDocTitle = doc.title,
                isSensitive = false,
                priority = 100,
              ),
            )
          }
          when (genderRaw) {
            "M" -> "Male"
            "F" -> "Female"
            else -> null
          }?.let { g ->
            offer(
              ExtractedProfileCandidate(
                fieldKey = "gender",
                label = "Gender",
                value = g,
                category = ProfileCategory.PERSONAL,
                sourceDocId = doc.id,
                sourceDocTitle = doc.title,
                isSensitive = false,
                priority = 100,
              ),
            )
          }
          if (nat == "IND") {
            offer(
              ExtractedProfileCandidate(
                fieldKey = "nationality",
                label = "Nationality",
                value = "Indian",
                category = ProfileCategory.PERSONAL,
                sourceDocId = doc.id,
                sourceDocTitle = doc.title,
                isSensitive = false,
                priority = 95,
              ),
            )
          }
        }

        // Fallback Passport No if MRZ wasn't clean
        val explicitPassport = doc.docNumber ?: passportNoRegex.find(combined)?.groupValues?.getOrNull(1)
        if (!explicitPassport.isNullOrBlank()) {
          offer(
            ExtractedProfileCandidate(
              fieldKey = "passport_number",
              label = "Passport Number",
              value = explicitPassport,
              category = ProfileCategory.GOVERNMENT_IDS,
              sourceDocId = doc.id,
              sourceDocTitle = doc.title,
              isSensitive = true,
              priority = 80,
            ),
          )
        }
      }

      // 2) PAN Card
      if (isPan) {
        val pan = doc.docNumber?.takeIf { panRegex.matches(it.trim()) }
          ?: panRegex.find(combined)?.groupValues?.getOrNull(1)
        if (!pan.isNullOrBlank()) {
          offer(
            ExtractedProfileCandidate(
              fieldKey = "pan_number",
              label = "PAN Card Number",
              value = pan.uppercase(),
              category = ProfileCategory.GOVERNMENT_IDS,
              sourceDocId = doc.id,
              sourceDocTitle = doc.title,
              isSensitive = true,
              priority = 95,
            ),
          )
        }
        extractLabeledLineValue(text, listOf("Name", "Applicant Name"))?.let { name ->
          if (looksLikePersonName(name)) {
            offer(
              ExtractedProfileCandidate(
                fieldKey = "full_name",
                label = "Full Name",
                value = titleCaseName(name),
                category = ProfileCategory.PERSONAL,
                sourceDocId = doc.id,
                sourceDocTitle = doc.title,
                isSensitive = false,
                priority = 85,
              ),
            )
          }
        }
        extractLabeledLineValue(text, listOf("Father's Name", "Fathers Name", "Father Name"))?.let { fname ->
          if (looksLikePersonName(fname)) {
            offer(
              ExtractedProfileCandidate(
                fieldKey = "father_name",
                label = "Father's Name",
                value = titleCaseName(fname),
                category = ProfileCategory.PERSONAL,
                sourceDocId = doc.id,
                sourceDocTitle = doc.title,
                isSensitive = false,
                priority = 90,
              ),
            )
          }
        }
      }

      // 3) Aadhaar Card
      if (isAadhaar) {
        val explicitAadhaar = doc.docNumber?.takeIf { aadhaarRegex.matches(it.trim()) }
        val textAadhaar =
          aadhaarRegex.findAll(text)
            .map { it.groupValues[1].replace("\\s+".toRegex(), "") }
            .firstOrNull { it.length == 12 && !it.startsWith("0") && !it.startsWith("1") }
            ?.chunked(4)
            ?.joinToString(" ")
        val aadhaarVal = explicitAadhaar ?: textAadhaar
        if (!aadhaarVal.isNullOrBlank()) {
          offer(
            ExtractedProfileCandidate(
              fieldKey = "aadhaar_number",
              label = "Aadhaar Number",
              value = aadhaarVal,
              category = ProfileCategory.GOVERNMENT_IDS,
              sourceDocId = doc.id,
              sourceDocTitle = doc.title,
              isSensitive = true,
              priority = 95,
            ),
          )
        }
        vidRegex.find(text)?.groupValues?.getOrNull(1)?.let { vid ->
          offer(
            ExtractedProfileCandidate(
              fieldKey = "aadhaar_vid",
              label = "Aadhaar Virtual ID (VID)",
              value = vid.replace("\\s+".toRegex(), "").chunked(4).joinToString(" "),
              category = ProfileCategory.GOVERNMENT_IDS,
              sourceDocId = doc.id,
              sourceDocTitle = doc.title,
              isSensitive = true,
              priority = 80,
            ),
          )
        }
        extractAddressBlock(text)?.let { addr ->
          offer(
            ExtractedProfileCandidate(
              fieldKey = "address",
              label = "Address",
              value = addr,
              category = ProfileCategory.PERSONAL,
              sourceDocId = doc.id,
              sourceDocTitle = doc.title,
              isSensitive = false,
              priority = 85,
            ),
          )
        }
      }

      // 4) Driving License / Voter ID / Domicile
      if ("driving" in titleLower && !doc.docNumber.isNullOrBlank()) {
        offer(
          ExtractedProfileCandidate(
            fieldKey = "dl_number",
            label = "Driving License Number",
            value = doc.docNumber,
            category = ProfileCategory.GOVERNMENT_IDS,
            sourceDocId = doc.id,
            sourceDocTitle = doc.title,
            isSensitive = true,
            priority = 90,
          ),
        )
      }
      if ("voter" in titleLower && !doc.docNumber.isNullOrBlank()) {
        offer(
          ExtractedProfileCandidate(
            fieldKey = "voter_id",
            label = "Voter ID (EPIC)",
            value = doc.docNumber,
            category = ProfileCategory.GOVERNMENT_IDS,
            sourceDocId = doc.id,
            sourceDocTitle = doc.title,
            isSensitive = true,
            priority = 90,
          ),
        )
      }

      // 5) General Personal Details (DOB, Gender, Email, Phone)
      dobLabeledRegex.find(combined)?.groupValues?.getOrNull(1)?.let { dob ->
        offer(
          ExtractedProfileCandidate(
            fieldKey = "dob",
            label = "Date of Birth",
            value = dob,
            category = ProfileCategory.PERSONAL,
            sourceDocId = doc.id,
            sourceDocTitle = doc.title,
            isSensitive = false,
            priority = if (isPan || isAadhaar) 85 else 60,
          ),
        )
      }

      if (text.contains("FEMALE", ignoreCase = true) || Regex("\\bF\\b").containsMatchIn(text) && isAadhaar) {
        offer(
          ExtractedProfileCandidate(
            fieldKey = "gender",
            label = "Gender",
            value = "Female",
            category = ProfileCategory.PERSONAL,
            sourceDocId = doc.id,
            sourceDocTitle = doc.title,
            isSensitive = false,
            priority = 65,
          ),
        )
      } else if (Regex("\\bMALE\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
        offer(
          ExtractedProfileCandidate(
            fieldKey = "gender",
            label = "Gender",
            value = "Male",
            category = ProfileCategory.PERSONAL,
            sourceDocId = doc.id,
            sourceDocTitle = doc.title,
            isSensitive = false,
            priority = 65,
          ),
        )
      }

      // Email & Phone (prefer Portfolio / Aadhaar / Insurance)
      val contactPriority = if (isPortfolio) 90 else if (isAadhaar || isAps) 80 else 50
      emailRegex.find(combined)?.groupValues?.getOrNull(1)?.let { email ->
        if (!email.contains("example.", true) && !email.contains("noreply", true)) {
          offer(
            ExtractedProfileCandidate(
              fieldKey = "email",
              label = "Email Address",
              value = email.lowercase(),
              category = ProfileCategory.CONTACT_FINANCE,
              sourceDocId = doc.id,
              sourceDocTitle = doc.title,
              isSensitive = false,
              priority = contactPriority,
            ),
          )
        }
      }
      if (isPortfolio || isAadhaar || isInsurance || combined.contains("mobile", true) || combined.contains("phone", true)) {
        phoneRegex.find(combined)?.groupValues?.getOrNull(1)?.let { phone ->
          offer(
            ExtractedProfileCandidate(
              fieldKey = "phone",
              label = "Phone Number",
              value = "+91 $phone",
              category = ProfileCategory.CONTACT_FINANCE,
              sourceDocId = doc.id,
              sourceDocTitle = doc.title,
              isSensitive = false,
              priority = contactPriority,
            ),
          )
        }
      }

      // 6) Portfolio / Work links
      if (isPortfolio) {
        githubRegex.find(combined)?.groupValues?.getOrNull(1)?.let { gh ->
          offer(
            ExtractedProfileCandidate(
              fieldKey = "github",
              label = "GitHub Profile",
              value = "https://$gh",
              category = ProfileCategory.CONTACT_FINANCE,
              sourceDocId = doc.id,
              sourceDocTitle = doc.title,
              isSensitive = false,
              priority = 80,
            ),
          )
        }
        linkedinRegex.find(combined)?.groupValues?.getOrNull(1)?.let { li ->
          offer(
            ExtractedProfileCandidate(
              fieldKey = "linkedin",
              label = "LinkedIn Profile",
              value = "https://$li",
              category = ProfileCategory.CONTACT_FINANCE,
              sourceDocId = doc.id,
              sourceDocTitle = doc.title,
              isSensitive = false,
              priority = 80,
            ),
          )
        }
        // Fallback name from portfolio title e.g. "Technical Portfolio Kunal Chaugule"
        val strippedPortfolioTitle =
          doc.title.replace(Regex("\\b(technical|portfolio|resume|cv|updated)\\b", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (looksLikePersonName(strippedPortfolioTitle) && strippedPortfolioTitle.split(" ").size in 2..3) {
          offer(
            ExtractedProfileCandidate(
              fieldKey = "full_name",
              label = "Full Name",
              value = titleCaseName(strippedPortfolioTitle),
              category = ProfileCategory.PERSONAL,
              sourceDocId = doc.id,
              sourceDocTitle = doc.title,
              isSensitive = false,
              priority = 55,
            ),
          )
        }
      }

      // 7) Education & Scores (IELTS, APS, Degree / Marksheets)
      if (isIelts) {
        ieltsOverallRegex.find(text)?.groupValues?.getOrNull(1)?.let { band ->
          offer(
            ExtractedProfileCandidate(
              fieldKey = "ielts_overall",
              label = "IELTS Overall Band",
              value = band,
              category = ProfileCategory.EDUCATION,
              sourceDocId = doc.id,
              sourceDocTitle = doc.title,
              isSensitive = false,
              priority = 90,
            ),
          )
        }
        ieltsTrfRegex.find(text)?.groupValues?.getOrNull(1)?.let { trf ->
          offer(
            ExtractedProfileCandidate(
              fieldKey = "ielts_trf",
              label = "IELTS TRF Number",
              value = trf,
              category = ProfileCategory.EDUCATION,
              sourceDocId = doc.id,
              sourceDocTitle = doc.title,
              isSensitive = false,
              priority = 90,
            ),
          )
        }
      }
      if (isAps) {
        apsRefRegex.find(text)?.groupValues?.getOrNull(1)?.let { aps ->
          offer(
            ExtractedProfileCandidate(
              fieldKey = "aps_certificate",
              label = "APS Reference / Certificate No.",
              value = aps,
              category = ProfileCategory.EDUCATION,
              sourceDocId = doc.id,
              sourceDocTitle = doc.title,
              isSensitive = false,
              priority = 85,
            ),
          )
        }
      }
      if (doc.category == DocCategory.EDUCATION) {
        cgpaRegex.find(text)?.groupValues?.getOrNull(1)?.let { cgpa ->
          offer(
            ExtractedProfileCandidate(
              fieldKey = "cgpa",
              label = "Degree CGPA",
              value = cgpa,
              category = ProfileCategory.EDUCATION,
              sourceDocId = doc.id,
              sourceDocTitle = doc.title,
              isSensitive = false,
              priority = if ("degree" in titleLower) 90 else 75,
            ),
          )
        }
      }

      // 8) Travel Insurance / Bank IFSC
      if (isInsurance) {
        policyRegex.find(text)?.groupValues?.getOrNull(1)?.let { policy ->
          offer(
            ExtractedProfileCandidate(
              fieldKey = "insurance_policy",
              label = "Insurance Policy Number",
              value = policy,
              category = ProfileCategory.CONTACT_FINANCE,
              sourceDocId = doc.id,
              sourceDocTitle = doc.title,
              isSensitive = true,
              priority = 80,
            ),
          )
        }
      }
      if (doc.category == DocCategory.FINANCE_TAX) {
        ifscRegex.find(text)?.groupValues?.getOrNull(1)?.let { ifsc ->
          offer(
            ExtractedProfileCandidate(
              fieldKey = "bank_ifsc",
              label = "Bank IFSC Code",
              value = ifsc,
              category = ProfileCategory.CONTACT_FINANCE,
              sourceDocId = doc.id,
              sourceDocTitle = doc.title,
              isSensitive = false,
              priority = 80,
            ),
          )
        }
      }
    }

    return bestByKey.values.sortedWith(compareBy({ it.category.sortOrder }, { it.label }))
  }

  private fun formatMrzDate(yymmdd: String, isExpiry: Boolean): String? {
    if (yymmdd.length != 6 || !yymmdd.all { it.isDigit() }) return null
    val yy = yymmdd.substring(0, 2).toIntOrNull() ?: return null
    val mm = yymmdd.substring(2, 4).toIntOrNull() ?: return null
    val dd = yymmdd.substring(4, 6).toIntOrNull() ?: return null
    if (mm !in 1..12 || dd !in 1..31) return null
    val year =
      if (isExpiry) {
        2000 + yy
      } else {
        if (yy <= 30) 2000 + yy else 1900 + yy
      }
    return "%02d/%02d/%04d".format(dd, mm, year)
  }

  private fun extractLabeledLineValue(text: String, labels: List<String>): String? {
    val lines = text.lines().map { it.trim() }.filter { it.isNotBlank() }
    for (i in lines.indices) {
      val line = lines[i]
      for (label in labels) {
        val inlineMatch =
          Regex("^${Regex.escape(label)}\\s*[:\\-]\\s*(.+)$", RegexOption.IGNORE_CASE).find(line)
        if (inlineMatch != null) {
          return inlineMatch.groupValues[1].trim()
        }
        if (line.equals(label, ignoreCase = true) && i + 1 < lines.size) {
          return lines[i + 1].trim()
        }
      }
    }
    return null
  }

  private fun extractAddressBlock(text: String): String? {
    val lines = text.lines().map { it.trim() }.filter { it.isNotBlank() }
    val startIdx =
      lines.indexOfFirst {
        it.contains("Address", ignoreCase = true) ||
          it.startsWith("S/O", ignoreCase = true) ||
          it.startsWith("D/O", ignoreCase = true) ||
          it.startsWith("C/O", ignoreCase = true)
      }
    if (startIdx < 0) return null
    val collected = mutableListOf<String>()
    for (i in startIdx until minOf(startIdx + 6, lines.size)) {
      val clean = lines[i].replace(Regex("^Address\\s*[:\\-]?\\s*", RegexOption.IGNORE_CASE), "").trim()
      if (clean.isNotBlank()) collected += clean
      if (pinCodeRegex.containsMatchIn(clean)) break
    }
    val joined = collected.joinToString(", ").take(200).trim()
    return joined.takeIf { it.length >= 12 && pinCodeRegex.containsMatchIn(it) }
  }

  private fun looksLikePersonName(candidate: String): Boolean {
    val words = candidate.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    if (words.size !in 2..5) return false
    return words.all { w -> w.all { it.isLetter() || it == '.' } }
  }

  private fun titleCaseName(raw: String): String {
    return raw
      .trim()
      .split(Regex("\\s+"))
      .filter { it.isNotBlank() }
      .joinToString(" ") { w ->
        w.lowercase().replaceFirstChar { it.titlecase() }
      }
  }
}
