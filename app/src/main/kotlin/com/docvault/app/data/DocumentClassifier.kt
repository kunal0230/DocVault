package com.docvault.app.data

data class ClassificationResult(
  val category: DocCategory,
  val suggestedTags: List<String>,
  val suggestedTitle: String? = null,
  val extractedDocNumber: String? = null,
  val isLikelySensitive: Boolean = false,
)

object DocumentClassifier {

  private val panNumberRegex = Regex("\\b([A-Z]{5}[0-9]{4}[A-Z])\\b")
  private val aadhaarNumberRegex = Regex("(?<!\\d)(\\d{4}[\\s-]?\\d{4}[\\s-]?\\d{4})(?!\\s?\\d|\\d)")
  private val passportNumberRegex = Regex("\\b([A-Z][0-9]{7})\\b")
  private val voterIdRegex = Regex("\\b([A-Z]{3}[0-9]{7})\\b")
  private val drivingLicenseRegex =
    Regex("\\b([A-Z]{2}[-\\s]?\\d{2}[-\\s]?(?:19|20)\\d{2}[-\\s]?\\d{7})\\b")
  private val cameraSuffixTagRegex =
    Regex("\\b(action[-_ ]?pan|top[-_ ]?shot|long[-_ ]?exposure|night[-_ ]?sight|portrait|photosphere|pano|burst|hdr|raw|original|edited|mp)\\b", RegexOption.IGNORE_CASE)
  private val genericFileNameRegex =
    Regex("^(img|dsc|pxl|scan|doc|document|file|whatsapp|screenshot|cam|photo|image)[-_ ]?\\d*.*", RegexOption.IGNORE_CASE)

  private data class Rule(
    val category: DocCategory,
    val tags: List<String>,
    val titleWords: Regex,
    val bodyWords: Regex? = null,
    val suggestedTitle: String? = null,
    val sensitive: Boolean = false,
    val titleWeight: Int = 12,
    val bodyWeight: Int = 3,
    val allowBodyOnlyCategory: Boolean = true,
  )

  private val rules =
    listOf(
      // Specific compound rules first (higher title weight)
      Rule(
        category = DocCategory.TRAVEL,
        tags = listOf("Travel", "Insurance"),
        titleWords = Regex("\\btravel\\s*insurance\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(travel\\s*insurance|trip\\s*cancellation|baggage\\s*loss|overseas\\s*mediclaim)\\b", RegexOption.IGNORE_CASE),
        titleWeight = 20,
        bodyWeight = 8,
      ),
      Rule(
        category = DocCategory.HEALTH,
        tags = listOf("Health", "Insurance"),
        titleWords = Regex("\\b(health\\s*insurance|mediclaim)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(health\\s*insurance|mediclaim|sum\\s*insured|cashless\\s*hospital)\\b", RegexOption.IGNORE_CASE),
        titleWeight = 20,
        bodyWeight = 8,
      ),
      // Identity documents
      Rule(
        category = DocCategory.IDENTITY,
        tags = listOf("ID", "PAN", "Tax", "KYC"),
        titleWords = Regex("\\b(pan\\s*card|epan|e-?pan|nsdl\\s*pan|utiitsl\\s*pan|pan)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(permanent\\s*account\\s*number|income\\s*tax\\s*department|e-?pan\\s*card|govt\\.?\\s*of\\s*india.*permanent\\s*account)\\b", RegexOption.IGNORE_CASE),
        suggestedTitle = "PAN Card",
        sensitive = true,
        titleWeight = 18,
        bodyWeight = 10,
      ),
      Rule(
        category = DocCategory.IDENTITY,
        tags = listOf("ID", "Aadhaar", "KYC"),
        titleWords = Regex("\\b(aadhaar|aadhar|adhaar|adhar|eaadhaar|e-?aadhaar|pvc\\s*aadhaar|uidai)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(aadhaar|aadhar|adhaar|uidai|unique\\s*identification\\s*authority|mera\\s*aadhaar|aadhaar\\s*no|enrolment\\s*no|vid\\s*:|help@uidai\\.gov\\.in)\\b", RegexOption.IGNORE_CASE),
        suggestedTitle = "Aadhaar Card",
        sensitive = true,
        titleWeight = 18,
        bodyWeight = 10,
      ),
      Rule(
        category = DocCategory.IDENTITY,
        tags = listOf("ID", "Passport", "Travel"),
        titleWords = Regex("\\b(passport|old\\s*passport|renewed\\s*passport)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(republic\\s*of\\s*india|ministry\\s*of\\s*external\\s*affairs|passport\\s*no|place\\s*of\\s*issue|type\\s*/\\s*code|p<ind|p<[a-z]{3})\\b", RegexOption.IGNORE_CASE),
        suggestedTitle = "Passport",
        sensitive = true,
        titleWeight = 18,
        bodyWeight = 8,
      ),
      Rule(
        category = DocCategory.IDENTITY,
        tags = listOf("ID", "Certificate"),
        titleWords = Regex("\\b(domicile|birth\\s*certificate|marriage\\s*certificate|death\\s*certificate|caste\\s*certificate|nationality\\s*certificate|income\\s*certificate|ews\\s*certificate|non[- ]creamy\\s*layer|bonafide|character\\s*certificate|police\\s*clearance|pcc|gazette|name\\s*change|living\\s*certificate)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(domicile\\s*certificate|certificate\\s*of\\s*domicile|certificate\\s*of\\s*birth|marriage\\s*certificate|police\\s*clearance\\s*certificate|tehsildar|tahsildar|sub\\s*divisional\\s*magistrate|municipal\\s*corporation|registrar\\s*of\\s*births)\\b", RegexOption.IGNORE_CASE),
        titleWeight = 16,
        bodyWeight = 6,
      ),
      Rule(
        category = DocCategory.IDENTITY,
        tags = listOf("ID", "Voter"),
        titleWords = Regex("\\b(voter\\s*id|voter\\s*card|voter|epic\\s*card|epic)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(election\\s*commission\\s*of\\s*india|elector\\s*photo\\s*identity|electors\\s*photo\\s*identity|epic\\s*no)\\b", RegexOption.IGNORE_CASE),
        suggestedTitle = "Voter ID",
        sensitive = true,
        titleWeight = 16,
        bodyWeight = 8,
      ),
      Rule(
        category = DocCategory.IDENTITY,
        tags = listOf("ID"),
        titleWords = Regex("\\b(ration\\s*card|oci\\s*card|pio\\s*card|abha\\s*card|abha|apaar|e-?shram|eshram|labour\\s*card|senior\\s*citizen\\s*card|national\\s*id|emirates\\s*id|green\\s*card|brp|residence\\s*permit|aufenthaltstitel|social\\s*security|ssn|blue\\s*card|arms\\s*licen[cs]e)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(overseas\\s*citizen\\s*of\\s*india|ayushman\\s*bharat\\s*health\\s*account|aufenthaltstitel|residence\\s*permit|social\\s*security\\s*number|ration\\s*card|national\\s*identity\\s*card)\\b", RegexOption.IGNORE_CASE),
        sensitive = true,
        titleWeight = 15,
        bodyWeight = 7,
      ),
      // Vehicle & Driving License
      Rule(
        category = DocCategory.VEHICLE,
        tags = listOf("ID", "Vehicle"),
        titleWords = Regex("\\b(driving\\s*licen[cs]e|driver\\s*licen[cs]e|learner\\s*licen[cs]e|idp|international\\s*driving|dl)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(driving\\s*licen[cs]e|transport\\s*department|sarathi|motor\\s*vehicles|valid\\s*till\\s*nt|cov\\s*lmv|mcwg)\\b", RegexOption.IGNORE_CASE),
        suggestedTitle = "Driving License",
        sensitive = true,
        titleWeight = 16,
        bodyWeight = 8,
      ),
      Rule(
        category = DocCategory.VEHICLE,
        tags = listOf("Vehicle"),
        titleWords = Regex("\\b(rc\\s*book|registration\\s*certificate|puc|pollution|fastag|vehicle|car\\s*insurance|bike\\s*insurance|two[- ]wheeler\\s*insurance|motor\\s*insurance|challan|road\\s*tax|hypothecation|vehicle\\s*noc)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(parivahan|chassis\\s*number|engine\\s*number|motor\\s*insurance|vehicle\\s*registration|pollution\\s*under\\s*control|certificate\\s*of\\s*registration|cubic\\s*capacity)\\b", RegexOption.IGNORE_CASE),
        titleWeight = 14,
        bodyWeight = 6,
      ),
      // Education (degrees, marksheets, IELTS, APS, transcripts)
      Rule(
        category = DocCategory.EDUCATION,
        tags = listOf("Education"),
        titleWords = Regex("\\b(marksheet|mark\\s*sheet|degree|convocation|provisional|diploma|transcript|ielts|toefl|gre|gmat|sat|pte|duolingo|aps|testas|hall\\s*ticket|admit\\s*card|scorecard|score\\s*card|rank\\s*card|transfer\\s*certificate|migration\\s*certificate|passing\\s*certificate|certificate|10th|12th|ssc|hsc|cbse|icse|b\\.?e\\.?|b\\.?tech|m\\.?tech|bca|mca|mba|semester|lor|sop|student\\s*id|scholarship)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(akademische\\s*pr[uü]fstelle|aps\\s*certificate|ielts|british\\s*council|test\\s*report\\s*form|university|cgpa|sgpa|bachelor\\s*of|master\\s*of|examination|semester|grade\\s*card|mark\\s*sheet|statement\\s*of\\s*marks|board\\s*of\\s*secondary|hall\\s*ticket|provisional\\s*certificate)\\b", RegexOption.IGNORE_CASE),
        titleWeight = 15,
        bodyWeight = 5,
      ),
      // Work & Portfolio
      Rule(
        category = DocCategory.WORK,
        tags = listOf("Work"),
        titleWords = Regex("\\b(portfolio|resume|cv|curriculum\\s*vitae|offer\\s*letter|experience\\s*letter|experience\\s*cert|relieving\\s*letter|payslip|pay\\s*slip|salary\\s*slip|appointment\\s*letter|confirmation\\s*letter|employment|internship|appraisal|nda|epf|uan|pf\\s*passbook|esic|gst\\s*certificate|gstin|udyam|msme|shop\\s*act|gumasta)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(technical\\s*portfolio|curriculum\\s*vitae|work\\s*experience|projects|skills|github\\.com|linkedin\\.com|salary\\s*slip|payslip|employee\\s*id|relieving\\s*letter|offer\\s*of\\s*employment|universal\\s*account\\s*number|employees\\s*provident\\s*fund|goods\\s*and\\s*services\\s*tax)\\b", RegexOption.IGNORE_CASE),
        titleWeight = 15,
        bodyWeight = 5,
      ),
      // Finance & Tax
      Rule(
        category = DocCategory.FINANCE_TAX,
        tags = listOf("Bank"),
        titleWords = Regex("\\b(bank\\s*statement|passbook|cancelled\\s*cheque|cheque|bank|hdfc|icici|sbi|axis\\s*bank|kotak|idfc|indusind|bob|pnb|canara|yes\\s*bank|fixed\\s*deposit|fd\\s*receipt|ppf|nps|pran|demat|cdsl|nsdl|mutual\\s*fund|cibil|credit\\s*report|credit\\s*card|loan\\s*sanction|noc\\s*loan|blocked\\s*account|sperrkonto|expatrio|fintiba|coracle|forex)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(ifsc\\s*code|bank\\s*statement|account\\s*statement|opening\\s*balance|closing\\s*balance|micr\\s*code|account\\s*number|sperrkonto|blocked\\s*account|fixed\\s*deposit|loan\\s*account|demat\\s*account|credit\\s*score|swift\\s*code|iban)\\b", RegexOption.IGNORE_CASE),
        sensitive = true,
        titleWeight = 14,
        bodyWeight = 5,
      ),
      Rule(
        category = DocCategory.FINANCE_TAX,
        tags = listOf("Tax"),
        titleWords = Regex("\\b(itr|itr[- ]?v|income\\s*tax|form\\s*16|form16|form\\s*16a|form\\s*26as|26as|ais|tis|tax\\s*return|tds\\s*certificate|tax\\s*challan|capital\\s*gain|steuer[- ]?id)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(income\\s*tax\\s*return|assessment\\s*year|indian\\s*income\\s*tax\\s*return\\s*verification|form\\s*no\\.?\\s*16|form\\s*26as|tax\\s*deducted\\s*at\\s*source|annual\\s*information\\s*statement|acknowledgement\\s*number)\\b", RegexOption.IGNORE_CASE),
        titleWeight = 14,
        bodyWeight = 6,
      ),
      // Health
      Rule(
        category = DocCategory.HEALTH,
        tags = listOf("Health"),
        titleWords = Regex("\\b(prescription|lab\\s*report|blood\\s*test|pathology|x-?ray|mri|ct\\s*scan|ultrasound|radiology|hospital|medical|discharge\\s*summary|vaccination|vaccine|cowin|rt-?pcr|fitness\\s*certificate|dental|optical|health)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(prescription|pathology|blood\\s*group|hemoglobin|diagnosis|discharge\\s*summary|vaccination\\s*certificate|cowin|beneficiary\\s*id|clinical\\s*report|referring\\s*doctor)\\b", RegexOption.IGNORE_CASE),
        titleWeight = 14,
        bodyWeight = 5,
      ),
      Rule(
        category = DocCategory.HEALTH,
        tags = listOf("Insurance"),
        titleWords = Regex("\\b(insurance|life\\s*insurance|term\\s*policy|lic|health\\s*card|cashless\\s*card)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(policy\\s*number|sum\\s*insured|premium\\s*amount|insurer|policyholder|nominee|life\\s*insurance\\s*corporation)\\b", RegexOption.IGNORE_CASE),
        titleWeight = 12,
        bodyWeight = 4,
      ),
      // Travel
      Rule(
        category = DocCategory.TRAVEL,
        tags = listOf("Travel"),
        titleWords = Regex("\\b(boarding\\s*pass|flight|pnr|e-?ticket|ticket|emirates|lufthansa|air\\s*india|indigo|vistara|akasa|spicejet|klm|qatar|etihad|irctc|railway|train\\s*ticket|bus\\s*ticket|redbus|visa|schengen|vfs|sponsorship|verpflichtungserkl[aä]rung|itinerary|hotel\\s*booking|hostel|airbnb|travel)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(boarding\\s*pass|flight\\s*no|pnr\\s*number|departure\\s*time|arrival\\s*time|visa\\s*type|schengen|vfs\\s*global|irctc|passenger\\s*name|booking\\s*reference|check-?in\\s*date|check-?out\\s*date)\\b", RegexOption.IGNORE_CASE),
        titleWeight = 14,
        bodyWeight = 5,
      ),
      // Property
      Rule(
        category = DocCategory.PROPERTY,
        tags = listOf("Property"),
        titleWords = Regex("\\b(rent\\s*agreement|rental\\s*agreement|leave\\s*and\\s*license|lease|sale\\s*deed|conveyance|registry|index\\s*ii|satbara|7/12|khata|encumbrance|allotment\\s*letter|possession\\s*letter|society\\s*noc|property|affidavit|stamp\\s*paper|notary|power\\s*of\\s*attorney|wohnrechtsvereinbarung)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(lease\\s*agreement|rental\\s*agreement|leave\\s*and\\s*license|landlord|tenant|licensor|licensee|sale\\s*deed|property\\s*tax|stamp\\s*duty|sub-?registrar|encumbrance)\\b", RegexOption.IGNORE_CASE),
        titleWeight = 14,
        bodyWeight = 5,
      ),
      // Bills & Receipts
      Rule(
        category = DocCategory.BILLS,
        tags = listOf("Bills"),
        titleWords = Regex("\\b(invoice|gst\\s*invoice|tax\\s*invoice|receipt|warranty|electricity\\s*bill|power\\s*bill|msedcl|bescom|broadband|wifi\\s*bill|internet\\s*bill|postpaid\\s*bill|water\\s*bill|gas\\s*bill|lpg|maintenance\\s*bill|fee\\s*receipt|bill)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(tax\\s*invoice|invoice\\s*no|invoice\\s*date|gstin|warranty\\s*card|total\\s*payable|amount\\s*paid|consumer\\s*no|billing\\s*period|transaction\\s*id)\\b", RegexOption.IGNORE_CASE),
        titleWeight = 12,
        bodyWeight = 4,
      ),
    )

  fun classify(
    title: String = "",
    fileName: String = "",
    extractedText: String = "",
    notes: String = "",
  ): ClassificationResult {
    val headerText =
      listOf(title, fileName, notes)
        .filter { it.isNotBlank() }
        .joinToString(" ")
        .replace('_', ' ')
        .replace('-', ' ')
        .replace('.', ' ')
        .replace(cameraSuffixTagRegex, " ")
        .replace(Regex("([a-z])([A-Z])"), "$1 $2")
        .replace(Regex("([A-Za-z])(\\d)"), "$1 $2")
    val bodyText = extractedText

    val categoryScores = mutableMapOf<DocCategory, Int>()
    val titleMatchedTags = linkedSetOf<String>()
    val winningCategoryMatchedTags = mutableMapOf<DocCategory, LinkedHashSet<String>>()
    var bestRuleWithTitle: Rule? = null
    var bestTitleScore = 0
    var sensitive = false

    for (rule in rules) {
      val headerMatches = rule.titleWords.findAll(headerText).count()
      val bodyTitleMatches = rule.titleWords.findAll(bodyText).count().coerceAtMost(3)
      val bodyPhraseMatches = rule.bodyWords?.findAll(bodyText)?.count()?.coerceAtMost(3) ?: 0

      val score =
        (headerMatches * rule.titleWeight) +
          ((bodyTitleMatches + bodyPhraseMatches) * rule.bodyWeight)

      if (score <= 0) continue

      categoryScores[rule.category] = (categoryScores[rule.category] ?: 0) + score
      if (headerMatches > 0) {
        titleMatchedTags += rule.tags
        if (rule.sensitive) sensitive = true
        if (score > bestTitleScore && rule.suggestedTitle != null) {
          bestTitleScore = score
          bestRuleWithTitle = rule
        }
      } else if (bodyPhraseMatches > 0 || bodyTitleMatches >= 2) {
        winningCategoryMatchedTags.getOrPut(rule.category) { linkedSetOf() } += rule.tags
        if (rule.sensitive && score >= 10) sensitive = true
        if (bestRuleWithTitle == null && rule.suggestedTitle != null && score >= 10) {
          bestRuleWithTitle = rule
        }
      }
    }

    // Fallback PAN/Aadhaar/Passport/Voter/DL regex check
    val panMatch = panNumberRegex.find("$headerText $bodyText")
    val aadhaarMatch = aadhaarNumberRegex.find("$headerText $bodyText")
    val passportMatch = passportNumberRegex.find("$headerText $bodyText")
    val voterMatch = voterIdRegex.find("$headerText $bodyText")
    val dlMatch = drivingLicenseRegex.find("$headerText $bodyText")

    val winningCategory =
      categoryScores.maxByOrNull { it.value }?.key ?: DocCategory.OTHER

    val finalTags = linkedSetOf<String>()
    // 1) Tags directly implied by title/filename
    finalTags += titleMatchedTags
    // 2) Tags matched in body for the winning category
    winningCategoryMatchedTags[winningCategory]?.let { finalTags += it }

    var extractedNumber: String? = null
    if (winningCategory == DocCategory.IDENTITY || winningCategory == DocCategory.VEHICLE) {
      if ("PAN" in finalTags) extractedNumber = panMatch?.groupValues?.getOrNull(1)
      if (extractedNumber == null && "Aadhaar" in finalTags) {
        extractedNumber = aadhaarMatch?.groupValues?.getOrNull(1)
      }
      if (extractedNumber == null && "Passport" in finalTags) {
        extractedNumber = passportMatch?.groupValues?.getOrNull(1)
      }
      if (extractedNumber == null && bestRuleWithTitle?.suggestedTitle == "Driving License") {
        extractedNumber = dlMatch?.groupValues?.getOrNull(1)
      }
      if (extractedNumber == null && bestRuleWithTitle?.suggestedTitle == "Voter ID") {
        extractedNumber = voterMatch?.groupValues?.getOrNull(1)
      }
    }

    val cleanTitle =
      if (bestRuleWithTitle?.suggestedTitle != null &&
        (title.isBlank() || genericFileNameRegex.matches(title.trim()))
      ) {
        bestRuleWithTitle.suggestedTitle
      } else {
        null
      }

    return ClassificationResult(
      category = winningCategory,
      suggestedTags = finalTags.take(4),
      suggestedTitle = cleanTitle,
      extractedDocNumber = extractedNumber,
      isLikelySensitive = sensitive,
    )
  }

  fun matchesSearch(doc: DocumentItem, query: String): Boolean {
    val tokens = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
    if (tokens.isEmpty()) return true

    val searchableBlob =
      buildString {
        append(doc.title).append(' ')
        append(doc.fileName).append(' ')
        append(doc.category.displayName).append(' ')
        append(doc.notes).append(' ')
        if (!doc.docNumber.isNullOrBlank()) append(doc.docNumber).append(' ')
        for (tag in doc.tags) {
          append(tag.name).append(' ')
        }
        if (doc.extractedText.isNotBlank()) {
          append(doc.extractedText)
        }
      }.lowercase()

    return tokens.all { token -> searchableBlob.contains(token) }
  }
}
