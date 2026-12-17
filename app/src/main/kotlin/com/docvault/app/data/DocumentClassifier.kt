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
  private val aadhaarNumberRegex = Regex("\\b(\\d{4}\\s?\\d{4}\\s?\\d{4})\\b")
  private val passportNumberRegex = Regex("\\b([A-Z][0-9]{7})\\b")
  private val genericFileNameRegex =
    Regex("^(img|dsc|pxl|scan|doc|document|file|whatsapp|screenshot|cam)[-_ ]?\\d*.*", RegexOption.IGNORE_CASE)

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
        titleWords = Regex("\\b(pan\\s*card|epan|pan)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(permanent\\s*account\\s*number|income\\s*tax\\s*department|e-?pan)\\b", RegexOption.IGNORE_CASE),
        suggestedTitle = "PAN Card",
        sensitive = true,
        titleWeight = 18,
        bodyWeight = 10,
      ),
      Rule(
        category = DocCategory.IDENTITY,
        tags = listOf("ID", "Aadhaar", "KYC"),
        titleWords = Regex("\\b(aadhaar|aadhar|adhaar|adhar|eaadhaar|uidai)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(aadhaar|aadhar|adhaar|uidai|unique\\s*identification\\s*authority|mera\\s*aadhaar|vid\\s*:)\\b", RegexOption.IGNORE_CASE),
        suggestedTitle = "Aadhaar Card",
        sensitive = true,
        titleWeight = 18,
        bodyWeight = 10,
      ),
      Rule(
        category = DocCategory.IDENTITY,
        tags = listOf("ID", "Passport", "Travel"),
        titleWords = Regex("\\bpassport\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(republic\\s*of\\s*india|ministry\\s*of\\s*external\\s*affairs|passport\\s*no|p<ind)\\b", RegexOption.IGNORE_CASE),
        suggestedTitle = "Passport",
        sensitive = true,
        titleWeight = 18,
        bodyWeight = 8,
      ),
      Rule(
        category = DocCategory.IDENTITY,
        tags = listOf("ID", "Certificate"),
        titleWords = Regex("\\b(domicile|birth\\s*certificate|marriage\\s*certificate|caste\\s*certificate|nationality\\s*certificate|income\\s*certificate|bonafide)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(domicile\\s*certificate|certificate\\s*of\\s*domicile|tehsildar|tahsildar|sub\\s*divisional\\s*magistrate|municipal\\s*corporation)\\b", RegexOption.IGNORE_CASE),
        titleWeight = 16,
        bodyWeight = 6,
      ),
      Rule(
        category = DocCategory.IDENTITY,
        tags = listOf("ID"),
        titleWords = Regex("\\b(voter\\s*id|voter|epic\\s*card)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(election\\s*commission\\s*of\\s*india|elector\\s*photo\\s*identity)\\b", RegexOption.IGNORE_CASE),
        suggestedTitle = "Voter ID",
        sensitive = true,
        titleWeight = 16,
        bodyWeight = 8,
      ),
      // Vehicle & Driving License
      Rule(
        category = DocCategory.VEHICLE,
        tags = listOf("ID", "Vehicle"),
        titleWords = Regex("\\b(driving\\s*licen[cs]e|driver\\s*licen[cs]e|dl)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(driving\\s*licen[cs]e|transport\\s*department|sarathi|motor\\s*vehicles)\\b", RegexOption.IGNORE_CASE),
        suggestedTitle = "Driving License",
        sensitive = true,
        titleWeight = 16,
        bodyWeight = 8,
      ),
      Rule(
        category = DocCategory.VEHICLE,
        tags = listOf("Vehicle"),
        titleWords = Regex("\\b(rc\\s*book|registration\\s*certificate|puc|pollution|fastag|vehicle|car\\s*insurance|bike\\s*insurance|motor\\s*insurance)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(parivahan|chassis\\s*number|engine\\s*number|motor\\s*insurance|vehicle\\s*registration)\\b", RegexOption.IGNORE_CASE),
        titleWeight = 14,
        bodyWeight = 6,
      ),
      // Education (degrees, marksheets, IELTS, APS, transcripts)
      Rule(
        category = DocCategory.EDUCATION,
        tags = listOf("Education"),
        titleWords = Regex("\\b(marksheet|degree|diploma|transcript|ielts|toefl|gre|gmat|sat|aps|admit\\s*card|scorecard|certificate|10th|12th|ssc|hsc|b\\.?e\\.?|b\\.?tech|semester)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(akademische\\s*pr[uü]fstelle|aps\\s*certificate|ielts|british\\s*council|university|cgpa|sgpa|bachelor\\s*of|master\\s*of|examination|semester|grade\\s*card)\\b", RegexOption.IGNORE_CASE),
        titleWeight = 15,
        bodyWeight = 5,
      ),
      // Work & Portfolio
      Rule(
        category = DocCategory.WORK,
        tags = listOf("Work"),
        titleWords = Regex("\\b(portfolio|resume|cv|curriculum\\s*vitae|offer\\s*letter|experience\\s*letter|relieving\\s*letter|payslip|salary\\s*slip|appointment\\s*letter|employment)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(technical\\s*portfolio|curriculum\\s*vitae|work\\s*experience|projects|skills|github\\.com|linkedin\\.com|salary\\s*slip|payslip|employee\\s*id)\\b", RegexOption.IGNORE_CASE),
        titleWeight = 15,
        bodyWeight = 5,
      ),
      // Finance & Tax
      Rule(
        category = DocCategory.FINANCE_TAX,
        tags = listOf("Bank"),
        titleWords = Regex("\\b(bank\\s*statement|passbook|cancelled\\s*cheque|cheque|bank|hdfc|icici|sbi|axis\\s*bank|kotak)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(ifsc\\s*code|bank\\s*statement|account\\s*statement|opening\\s*balance|closing\\s*balance|micr\\s*code)\\b", RegexOption.IGNORE_CASE),
        sensitive = true,
        titleWeight = 14,
        bodyWeight = 5,
      ),
      Rule(
        category = DocCategory.FINANCE_TAX,
        tags = listOf("Tax"),
        titleWords = Regex("\\b(itr|income\\s*tax|form\\s*16|form16|form\\s*26as|26as|tax\\s*return)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(income\\s*tax\\s*return|assessment\\s*year|form\\s*no\\.?\\s*16|form\\s*26as|tax\\s*deducted\\s*at\\s*source)\\b", RegexOption.IGNORE_CASE),
        titleWeight = 14,
        bodyWeight = 6,
      ),
      // Health
      Rule(
        category = DocCategory.HEALTH,
        tags = listOf("Health"),
        titleWords = Regex("\\b(prescription|lab\\s*report|blood\\s*test|hospital|medical|vaccination|cowin|health)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(prescription|pathology|blood\\s*group|diagnosis|discharge\\s*summary|vaccination\\s*certificate)\\b", RegexOption.IGNORE_CASE),
        titleWeight = 14,
        bodyWeight = 5,
      ),
      Rule(
        category = DocCategory.HEALTH,
        tags = listOf("Insurance"),
        titleWords = Regex("\\binsurance\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(policy\\s*number|sum\\s*insured|premium\\s*amount|insurer)\\b", RegexOption.IGNORE_CASE),
        titleWeight = 12,
        bodyWeight = 4,
      ),
      // Travel
      Rule(
        category = DocCategory.TRAVEL,
        tags = listOf("Travel"),
        titleWords = Regex("\\b(boarding\\s*pass|flight|pnr|e-?ticket|emirates|lufthansa|air\\s*india|indigo|irctc|railway|visa|itinerary|hotel\\s*booking|travel)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(boarding\\s*pass|flight\\s*no|pnr\\s*number|departure\\s*time|arrival\\s*time|visa\\s*type|schengen)\\b", RegexOption.IGNORE_CASE),
        titleWeight = 14,
        bodyWeight = 5,
      ),
      // Property
      Rule(
        category = DocCategory.PROPERTY,
        tags = listOf("Property"),
        titleWords = Regex("\\b(rent\\s*agreement|lease|sale\\s*deed|property|affidavit|stamp\\s*paper|notary)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(lease\\s*agreement|rental\\s*agreement|landlord|tenant|sale\\s*deed|property\\s*tax)\\b", RegexOption.IGNORE_CASE),
        titleWeight = 14,
        bodyWeight = 5,
      ),
      // Bills & Receipts
      Rule(
        category = DocCategory.BILLS,
        tags = listOf("Bills"),
        titleWords = Regex("\\b(invoice|receipt|warranty|electricity\\s*bill|broadband|water\\s*bill|bill)\\b", RegexOption.IGNORE_CASE),
        bodyWords = Regex("\\b(tax\\s*invoice|invoice\\s*no|warranty\\s*card|total\\s*payable)\\b", RegexOption.IGNORE_CASE),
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

    // Fallback PAN regex check only if Income Tax context exists
    val panMatch = panNumberRegex.find("$headerText $bodyText")
    val aadhaarMatch = aadhaarNumberRegex.find("$headerText $bodyText")
    val passportMatch = passportNumberRegex.find("$headerText $bodyText")

    val winningCategory =
      categoryScores.maxByOrNull { it.value }?.key ?: DocCategory.OTHER

    val finalTags = linkedSetOf<String>()
    // 1) Tags directly implied by title/filename
    finalTags += titleMatchedTags
    // 2) Tags matched in body for the winning category
    winningCategoryMatchedTags[winningCategory]?.let { finalTags += it }

    var extractedNumber: String? = null
    if (winningCategory == DocCategory.IDENTITY) {
      if ("PAN" in finalTags) extractedNumber = panMatch?.groupValues?.getOrNull(1)
      if (extractedNumber == null && "Aadhaar" in finalTags) {
        extractedNumber = aadhaarMatch?.groupValues?.getOrNull(1)
      }
      if (extractedNumber == null && "Passport" in finalTags) {
        extractedNumber = passportMatch?.groupValues?.getOrNull(1)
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
