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
  val verificationStatus: ProfileVerificationStatus = ProfileVerificationStatus.UNVERIFIED,
  val verificationDetail: String? = null,
)

private enum class OwnershipLevel {
  OWNER_VERIFIED,
  OWNER_PROBABLE,
  OTHER_PERSON,
}

private data class OwnerIdentity(
  val fullName: String?,
  val firstName: String?,
  val lastName: String?,
  val allNameTokens: Set<String>,
  val dob: String?,
  val birthYear: String?,
  val knownRelationFirstNames: Set<String>,
)

object ProfileExtractor {

  private val mrzLine1Regex = Regex("P<[A-Z]{3}([A-Z]+(?:<[A-Z]+)*)<<([A-Z<]+)")
  private val mrzLine2Regex =
    Regex("([A-Z0-9<]{9})([0-9<])([A-Z]{3})(\\d{6})([0-9])([MFX<])(\\d{6})([0-9])")
  private val mrzLine2LooseRegex =
    Regex("([A-Z0-9]{7,9})<?[0-9]([A-Z]{3})(\\d{6})[0-9]([MFX<])(\\d{6})")
  private val panRegex = Regex("\\b([A-Z]{3}[ABCFGHLJPTF][A-Z][0-9]{4}[A-Z])\\b")
  private val aadhaarRegex = Regex("(?<!\\d)(\\d{4}\\s?\\d{4}\\s?\\d{4})(?!\\s?\\d{4}|\\d)")
  private val vidRegex =
    Regex("(?:VID|Virtual\\s*ID)[:\\s-]*(\\d{4}\\s?\\d{4}\\s?\\d{4}\\s?\\d{4})", RegexOption.IGNORE_CASE)
  private val passportNoRegex = Regex("\\b([A-Z][0-9]{7})\\b")
  private val emailRegex = Regex("\\b([A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,})\\b")
  private val phoneRegex = Regex("(?:\\+91[\\s-]?)?([6-9]\\d{9})\\b")
  private val dobLabeledRegex =
    Regex("(?:Date\\s*of\\s*Birth|DOB|Birth\\s*Date)\\s*[:\\-]?\\s*(\\d{2}[/-]\\d{2}[/-]\\d{4})", RegexOption.IGNORE_CASE)
  private val yobRegex =
    Regex("(?:Year\\s*of\\s*Birth|YOB)\\s*[:\\-]?\\s*((?:19|20)\\d{2})", RegexOption.IGNORE_CASE)
  private val ifscRegex = Regex("\\b([A-Z]{4}0[A-Z0-9]{6})\\b")
  private val githubRegex = Regex("(?:https?://)?(?:www\\.)?(github\\.com/[A-Za-z0-9_-]+)", RegexOption.IGNORE_CASE)
  private val linkedinRegex = Regex("(?:https?://)?(?:www\\.)?(linkedin\\.com/in/[A-Za-z0-9_-]+)", RegexOption.IGNORE_CASE)
  private val ieltsOverallRegex =
    Regex("(?:Overall\\s*(?:Band\\s*Score)?|Band\\s*Score)\\s*[:\\-]?\\s*([4-9](?:\\.0|\\.5)?)", RegexOption.IGNORE_CASE)
  private val ieltsTrfRegex =
    Regex("(?:TRF\\s*(?:Number|No\\.?)|Test\\s*Report\\s*Form\\s*Number)\\s*[:\\-]?\\s*([A-Z0-9]{10,20})", RegexOption.IGNORE_CASE)
  private val cgpaRegex = Regex("(?:CGPA|GPA)\\s*[:\\-]?\\s*(\\d{1,2}\\.\\d{1,2})", RegexOption.IGNORE_CASE)
  private val apsRefRegex =
    Regex("(?:Certificate\\s*No\\.?|APS[- ]?(?:No|ID|Ref)|Reference\\s*No\\.?)\\s*[:\\-]?\\s*([A-Z0-9/-]{5,20})", RegexOption.IGNORE_CASE)
  private val policyRegex =
    Regex("(?:Policy\\s*(?:No\\.?|Number)|Certificate\\s*No\\.?)\\s*[:\\-]?\\s*([A-Z0-9/-]{6,24})", RegexOption.IGNORE_CASE)
  private val pinCodeRegex = Regex("\\b[1-9]\\d{5}\\b")

  private val explicitOtherRelationRegex =
    Regex(
      "\\b(father|mother|mom|dad|papa|mummy|mata|pita|wife|husband|spouse|brother|sister|son|daughter|sponsor|sponsorship|guardian|parent|uncle|aunt)\\b",
      RegexOption.IGNORE_CASE,
    )

  private val relationLineRegex =
    Regex(
      "(father|mother|husband|wife|spouse|guardian|sponsor|\\bS\\s*/\\s*O\\b|\\bD\\s*/\\s*O\\b|\\bW\\s*/\\s*O\\b|\\bC\\s*/\\s*O\\b)",
      RegexOption.IGNORE_CASE,
    )

  private val corporateEmailPrefixes =
    setOf(
      "info", "support", "care", "help", "helpdesk", "claims", "claim", "service", "services",
      "admissions", "admission", "contact", "admin", "team", "hello", "desk", "noreply",
      "no-reply", "donotreply", "booking", "bookings", "travel", "insure", "insurance",
      "customercare", "customerservice", "feedback", "enquiries", "enquiry",
    )

  private val titleStopwords =
    setOf(
      "aadhaar", "adhaar", "aadhar", "uidai", "eaadhaar", "masked", "pan", "card", "passport",
      "license", "licence", "driving", "driver", "voter", "epic", "domicile", "birth",
      "certificate", "cert", "marksheet", "marksheets", "degree", "updated", "new", "old",
      "copy", "scan", "scanned", "photo", "pdf", "jpg", "jpeg", "png", "img", "image",
      "travel", "insurance", "policy", "sponsorship", "sponsor", "letter", "mail",
      "confirmation", "ticket", "technical", "portfolio", "resume", "cv", "work", "id",
      "kyc", "tax", "bank", "statement", "passbook", "cheque", "health", "medical",
      "vaccine", "vaccination", "vehicle", "puc", "pcc", "aps", "ielts", "itr", "form",
      "personal", "official", "document", "doc", "front", "back", "page", "pages", "merged",
      "combined", "indian", "india", "govt", "government", "original", "final", "latest",
      "self", "mine", "number", "home", "house", "flat", "rent", "rental", "agreement",
      "admission", "offer", "visa", "permit", "residence", "resident", "test", "competency",
      "compentancy", "vfs", "emirates", "graz", "ice", "wohnrechtsvereinbarung",
    )

  fun extractFromDocuments(documents: List<DocumentItem>): List<ExtractedProfileCandidate> {
    if (documents.isEmpty()) return emptyList()

    val owner = inferPrimaryOwner(documents)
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
      val ownership = assessDocumentOwnership(doc, owner)
      if (ownership == OwnershipLevel.OTHER_PERSON) continue

      val text = doc.extractedText
      val titleLower = doc.title.lowercase()
      val tagsLower = doc.tags.map { it.name.lowercase() }.toSet()
      val combined = listOf(doc.title, doc.notes, text).joinToString("\n")
      val ownerBoost = if (ownership == OwnershipLevel.OWNER_VERIFIED) 25 else 0

      val isPassport = "passport" in titleLower || "passport" in tagsLower || text.contains("P<", ignoreCase = true)
      val isPan = Regex("\\bpan\\b", RegexOption.IGNORE_CASE).containsMatchIn(doc.title) || "pan" in tagsLower || text.contains("Permanent Account Number", ignoreCase = true)
      val isAadhaar = "aadhaar" in titleLower || "adhaar" in titleLower || "aadhar" in titleLower || "aadhaar" in tagsLower || text.contains("UIDAI", ignoreCase = true)
      val isIelts = "ielts" in titleLower || text.contains("IELTS", ignoreCase = true)
      val isAps = Regex("\\baps\\b", RegexOption.IGNORE_CASE).containsMatchIn(doc.title) || text.contains("Akademische", ignoreCase = true)
      val isPortfolio = "portfolio" in titleLower || "resume" in titleLower || "cv" in titleLower || doc.category == DocCategory.WORK
      val isInsurance = "insurance" in titleLower || "insurance" in tagsLower
      val isTicketOrMail = "ticket" in titleLower || "confirmation" in titleLower || "mail" in titleLower

      // 1) Passport MRZ
      if (isPassport) {
        val mrzLines = text.lines().map { it.replace(" ", "").uppercase() }
        val normalizedMrz = mrzLines.joinToString("\n")
        mrzLine1Regex.find(normalizedMrz)?.let { m ->
          val surname = m.groupValues[1].replace('<', ' ').trim()
          val given = m.groupValues[2].replace('<', ' ').trim()
          val fullName = listOf(given, surname).filter { it.isNotBlank() }.joinToString(" ")
          if (fullName.length >= 4) {
            val verified = ownership == OwnershipLevel.OWNER_VERIFIED
            offer(
              ExtractedProfileCandidate(
                fieldKey = "full_name",
                label = "Full Name",
                value = titleCaseName(fullName),
                category = ProfileCategory.PERSONAL,
                sourceDocId = doc.id,
                sourceDocTitle = doc.title,
                isSensitive = false,
                priority = 100 + ownerBoost,
                verificationStatus =
                  if (verified) ProfileVerificationStatus.VERIFIED else ProfileVerificationStatus.UNVERIFIED,
                verificationDetail = "Passport MRZ",
              ),
            )
          }
        }

        val strictMrz = mrzLine2Regex.find(normalizedMrz)
        val looseMrz = if (strictMrz == null) mrzLine2LooseRegex.find(normalizedMrz) else null
        if (strictMrz != null) {
          val pNumRaw = strictMrz.groupValues[1]
          val pNumCheck = strictMrz.groupValues[2].firstOrNull()
          val pNum = pNumRaw.replace("<", "")
          val nat = strictMrz.groupValues[3]
          val dobRaw = strictMrz.groupValues[4]
          val dobCheck = strictMrz.groupValues[5].firstOrNull()
          val genderRaw = strictMrz.groupValues[6]
          val expRaw = strictMrz.groupValues[7]
          val expCheck = strictMrz.groupValues[8].firstOrNull()

          val pNumValid = pNumCheck != null && computeMrzCheckDigit(pNumRaw) == pNumCheck
          val dobValid = dobCheck != null && computeMrzCheckDigit(dobRaw) == dobCheck
          val expValid = expCheck != null && computeMrzCheckDigit(expRaw) == expCheck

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
                priority = (if (pNumValid) 120 else 95) + ownerBoost,
                verificationStatus =
                  if (pNumValid && ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
                  else ProfileVerificationStatus.UNVERIFIED,
                verificationDetail = if (pNumValid) "MRZ Checksum Verified" else "MRZ Pattern",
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
                priority = (if (dobValid) 120 else 95) + ownerBoost,
                verificationStatus =
                  if (dobValid && ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
                  else ProfileVerificationStatus.UNVERIFIED,
                verificationDetail = if (dobValid) "MRZ Checksum Verified" else "Passport MRZ",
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
                priority = (if (expValid) 120 else 95) + ownerBoost,
                verificationStatus =
                  if (expValid && ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
                  else ProfileVerificationStatus.UNVERIFIED,
                verificationDetail = if (expValid) "MRZ Checksum Verified" else "Passport MRZ",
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
                priority = 100 + ownerBoost,
                verificationStatus =
                  if (ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
                  else ProfileVerificationStatus.UNVERIFIED,
                verificationDetail = "Passport MRZ",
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
                priority = 95 + ownerBoost,
                verificationStatus =
                  if (ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
                  else ProfileVerificationStatus.UNVERIFIED,
                verificationDetail = "Passport MRZ",
              ),
            )
          }
        } else if (looseMrz != null) {
          val pNum = looseMrz.groupValues[1].replace("<", "")
          val nat = looseMrz.groupValues[2]
          val dobRaw = looseMrz.groupValues[3]
          val genderRaw = looseMrz.groupValues[4]
          val expRaw = looseMrz.groupValues[5]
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
                priority = 95 + ownerBoost,
                verificationStatus =
                  if (ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
                  else ProfileVerificationStatus.UNVERIFIED,
                verificationDetail = "Passport MRZ",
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
                priority = 95 + ownerBoost,
                verificationStatus =
                  if (ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
                  else ProfileVerificationStatus.UNVERIFIED,
                verificationDetail = "Passport MRZ",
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
                priority = 95 + ownerBoost,
                verificationStatus =
                  if (ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
                  else ProfileVerificationStatus.UNVERIFIED,
                verificationDetail = "Passport MRZ",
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
                priority = 95 + ownerBoost,
                verificationStatus =
                  if (ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
                  else ProfileVerificationStatus.UNVERIFIED,
                verificationDetail = "Passport MRZ",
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
                priority = 95 + ownerBoost,
                verificationStatus =
                  if (ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
                  else ProfileVerificationStatus.UNVERIFIED,
                verificationDetail = "Passport MRZ",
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
              priority = 75 + ownerBoost,
              verificationStatus =
                if (ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
                else ProfileVerificationStatus.UNVERIFIED,
              verificationDetail = "Passport Pattern",
            ),
          )
        }
      }

      // 2) PAN Card
      if (isPan) {
        val explicitPan = doc.docNumber?.trim()?.uppercase()?.takeIf { panRegex.matches(it) }
        val textPan =
          panRegex.findAll(combined)
            .map { it.groupValues[1].uppercase() }
            .firstOrNull { cand -> isPersonalPanMatchingOwner(cand, owner) }
            ?: panRegex.find(combined)?.groupValues?.getOrNull(1)?.uppercase()?.takeIf { cand ->
              cand[3] == 'P' && (owner.lastName == null || cand[4].lowercaseChar() == owner.lastName.first())
            }
        val pan = explicitPan ?: textPan
        if (!pan.isNullOrBlank()) {
          val surnameInitialMatch =
            pan[3] == 'P' && (owner.lastName == null || pan[4].lowercaseChar() == owner.lastName.first())
          val verified = ownership == OwnershipLevel.OWNER_VERIFIED && surnameInitialMatch
          offer(
            ExtractedProfileCandidate(
              fieldKey = "pan_number",
              label = "PAN Card Number",
              value = pan,
              category = ProfileCategory.GOVERNMENT_IDS,
              sourceDocId = doc.id,
              sourceDocTitle = doc.title,
              isSensitive = true,
              priority = (if (surnameInitialMatch) 105 else 85) + ownerBoost,
              verificationStatus =
                if (verified) ProfileVerificationStatus.VERIFIED else ProfileVerificationStatus.UNVERIFIED,
              verificationDetail = if (verified) "PAN Format + Owner Match" else "PAN Format",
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
                priority = 80 + ownerBoost,
                verificationStatus =
                  if (ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
                  else ProfileVerificationStatus.UNVERIFIED,
                verificationDetail = "PAN Card",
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
                priority = 90 + ownerBoost,
                verificationStatus =
                  if (ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
                  else ProfileVerificationStatus.UNVERIFIED,
                verificationDetail = "Verified PAN",
              ),
            )
          }
        }
      }

      // 3) Aadhaar Card (Verhoeff Checksum + Ownership Check!)
      if (isAadhaar) {
        val explicitAadhaarRaw = doc.docNumber?.replace("\\s+".toRegex(), "")
        val explicitValid =
          explicitAadhaarRaw != null &&
            explicitAadhaarRaw.length == 12 &&
            explicitAadhaarRaw.all { it.isDigit() } &&
            !explicitAadhaarRaw.startsWith("0") &&
            !explicitAadhaarRaw.startsWith("1")
        val explicitFormatted =
          if (explicitValid) explicitAadhaarRaw.chunked(4).joinToString(" ") else null

        val verifiedTextAadhaar =
          aadhaarRegex.findAll(text)
            .map { it.groupValues[1].replace("\\s+".toRegex(), "") }
            .firstOrNull { digits ->
              digits.length == 12 &&
                !digits.startsWith("0") &&
                !digits.startsWith("1") &&
                isValidVerhoeff(digits)
            }
            ?.chunked(4)
            ?.joinToString(" ")

        val aadhaarVal = explicitFormatted ?: verifiedTextAadhaar
        if (!aadhaarVal.isNullOrBlank()) {
          val digits = aadhaarVal.replace(" ", "")
          val verhoeffOk = isValidVerhoeff(digits)
          val verified = ownership == OwnershipLevel.OWNER_VERIFIED && verhoeffOk
          offer(
            ExtractedProfileCandidate(
              fieldKey = "aadhaar_number",
              label = "Aadhaar Number",
              value = aadhaarVal,
              category = ProfileCategory.GOVERNMENT_IDS,
              sourceDocId = doc.id,
              sourceDocTitle = doc.title,
              isSensitive = true,
              priority = (if (verhoeffOk) 110 else 80) + ownerBoost,
              verificationStatus =
                if (verified) ProfileVerificationStatus.VERIFIED else ProfileVerificationStatus.UNVERIFIED,
              verificationDetail =
                if (verified) "Verhoeff + Owner Verified"
                else if (verhoeffOk) "Verhoeff Checksum"
                else "Manual Doc Number",
            ),
          )
        }

        vidRegex.find(text)?.groupValues?.getOrNull(1)?.let { vid ->
          val cleanVid = vid.replace("\\s+".toRegex(), "")
          val vidVerhoeffOk = isValidVerhoeff(cleanVid)
          val verified = ownership == OwnershipLevel.OWNER_VERIFIED && vidVerhoeffOk
          offer(
            ExtractedProfileCandidate(
              fieldKey = "aadhaar_vid",
              label = "Aadhaar Virtual ID (VID)",
              value = cleanVid.chunked(4).joinToString(" "),
              category = ProfileCategory.GOVERNMENT_IDS,
              sourceDocId = doc.id,
              sourceDocTitle = doc.title,
              isSensitive = true,
              priority = (if (vidVerhoeffOk) 95 else 75) + ownerBoost,
              verificationStatus =
                if (verified) ProfileVerificationStatus.VERIFIED else ProfileVerificationStatus.UNVERIFIED,
              verificationDetail = if (verified) "Owner Verified" else "Aadhaar VID",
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
              priority = 85 + ownerBoost,
              verificationStatus =
                if (ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
                else ProfileVerificationStatus.UNVERIFIED,
              verificationDetail = "Aadhaar Card",
            ),
          )
        }
      }

      // 4) Driving License / Voter ID
      if (("driving" in titleLower || "licence" in titleLower || "license" in titleLower) && !doc.docNumber.isNullOrBlank()) {
        offer(
          ExtractedProfileCandidate(
            fieldKey = "dl_number",
            label = "Driving License Number",
            value = doc.docNumber,
            category = ProfileCategory.GOVERNMENT_IDS,
            sourceDocId = doc.id,
            sourceDocTitle = doc.title,
            isSensitive = true,
            priority = 90 + ownerBoost,
            verificationStatus =
              if (ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
              else ProfileVerificationStatus.UNVERIFIED,
            verificationDetail = "Driving License",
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
            priority = 90 + ownerBoost,
            verificationStatus =
              if (ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
              else ProfileVerificationStatus.UNVERIFIED,
            verificationDetail = "Voter ID",
          ),
        )
      }

      // 5) General Personal Details (DOB, Gender, Email, Phone)
      dobLabeledRegex.find(combined)?.groupValues?.getOrNull(1)?.let { dob ->
        val cleanDob = dob.replace('-', '/')
        offer(
          ExtractedProfileCandidate(
            fieldKey = "dob",
            label = "Date of Birth",
            value = cleanDob,
            category = ProfileCategory.PERSONAL,
            sourceDocId = doc.id,
            sourceDocTitle = doc.title,
            isSensitive = false,
            priority = (if (isPan || isAadhaar) 85 else 55) + ownerBoost,
            verificationStatus =
              if (ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
              else ProfileVerificationStatus.UNVERIFIED,
            verificationDetail = if (isPan) "PAN Card" else if (isAadhaar) "Aadhaar" else "Document DOB",
          ),
        )
      }

      if (text.contains("FEMALE", ignoreCase = true) || (Regex("\\bF\\b").containsMatchIn(text) && isAadhaar)) {
        offer(
          ExtractedProfileCandidate(
            fieldKey = "gender",
            label = "Gender",
            value = "Female",
            category = ProfileCategory.PERSONAL,
            sourceDocId = doc.id,
            sourceDocTitle = doc.title,
            isSensitive = false,
            priority = 65 + ownerBoost,
            verificationStatus =
              if (ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
              else ProfileVerificationStatus.UNVERIFIED,
            verificationDetail = "ID Document",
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
            priority = 65 + ownerBoost,
            verificationStatus =
              if (ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
              else ProfileVerificationStatus.UNVERIFIED,
            verificationDetail = "ID Document",
          ),
        )
      }

      // Email & Phone (prefer Portfolio / Owner Resume / Aadhaar; reject corporate support addresses)
      if (!isTicketOrMail) {
        val contactPriority = (if (isPortfolio) 95 else if (isAadhaar || isAps) 80 else 50) + ownerBoost
        val bestEmail =
          emailRegex.findAll(combined)
            .map { it.groupValues[1].lowercase() }
            .firstOrNull { email ->
              val local = email.substringBefore('@')
              !email.contains("example.", true) &&
                local !in corporateEmailPrefixes &&
                corporateEmailPrefixes.none { prefix -> local.startsWith("$prefix.") || local.startsWith("${prefix}_") }
            }
        if (bestEmail != null) {
          val matchesOwner =
            ownership == OwnershipLevel.OWNER_VERIFIED ||
              (owner.firstName != null && bestEmail.contains(owner.firstName, ignoreCase = true))
          offer(
            ExtractedProfileCandidate(
              fieldKey = "email",
              label = "Email Address",
              value = bestEmail,
              category = ProfileCategory.CONTACT_FINANCE,
              sourceDocId = doc.id,
              sourceDocTitle = doc.title,
              isSensitive = false,
              priority = contactPriority + (if (matchesOwner) 15 else 0),
              verificationStatus =
                if (matchesOwner && (isPortfolio || ownership == OwnershipLevel.OWNER_VERIFIED)) {
                  ProfileVerificationStatus.VERIFIED
                } else {
                  ProfileVerificationStatus.UNVERIFIED
                },
              verificationDetail = if (isPortfolio) "Resume / Portfolio" else "Document Contact",
            ),
          )
        }
        if (isPortfolio || isAadhaar || isAps || combined.contains("mobile", true) || combined.contains("phone", true)) {
          phoneRegex.find(combined)?.groupValues?.getOrNull(1)?.let { phone ->
            if (!isInsurance || ownership == OwnershipLevel.OWNER_VERIFIED) {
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
                  verificationStatus =
                    if (ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
                    else ProfileVerificationStatus.UNVERIFIED,
                  verificationDetail = if (isPortfolio) "Resume / Portfolio" else "ID / Document",
                ),
              )
            }
          }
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
              priority = 80 + ownerBoost,
              verificationStatus =
                if (ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
                else ProfileVerificationStatus.UNVERIFIED,
              verificationDetail = "Resume / Portfolio",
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
              priority = 80 + ownerBoost,
              verificationStatus =
                if (ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
                else ProfileVerificationStatus.UNVERIFIED,
              verificationDetail = "Resume / Portfolio",
            ),
          )
        }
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
              priority = 55 + ownerBoost,
              verificationStatus =
                if (ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
                else ProfileVerificationStatus.UNVERIFIED,
              verificationDetail = "Portfolio Title",
            ),
          )
        }
      }

      // 7) Education & Scores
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
              priority = 90 + ownerBoost,
              verificationStatus =
                if (ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
                else ProfileVerificationStatus.UNVERIFIED,
              verificationDetail = "IELTS TRF",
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
              priority = 90 + ownerBoost,
              verificationStatus =
                if (ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
                else ProfileVerificationStatus.UNVERIFIED,
              verificationDetail = "IELTS TRF",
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
              priority = 85 + ownerBoost,
              verificationStatus =
                if (ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
                else ProfileVerificationStatus.UNVERIFIED,
              verificationDetail = "APS Certificate",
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
              priority = (if ("degree" in titleLower) 90 else 75) + ownerBoost,
              verificationStatus =
                if (ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
                else ProfileVerificationStatus.UNVERIFIED,
              verificationDetail = "Degree / Marksheet",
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
              priority = 80 + ownerBoost,
              verificationStatus =
                if (ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
                else ProfileVerificationStatus.UNVERIFIED,
              verificationDetail = "Insurance Policy",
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
              priority = 80 + ownerBoost,
              verificationStatus =
                if (ownership == OwnershipLevel.OWNER_VERIFIED) ProfileVerificationStatus.VERIFIED
                else ProfileVerificationStatus.UNVERIFIED,
              verificationDetail = "Bank Document",
            ),
          )
        }
      }
    }

    return bestByKey.values.sortedWith(compareBy({ it.category.sortOrder }, { it.label }))
  }

  private fun inferPrimaryOwner(documents: List<DocumentItem>): OwnerIdentity {
    val firstNameScores = linkedMapOf<String, Int>()
    val fullNameCandidates = mutableListOf<Triple<String, Int, String?>>() // fullName, score, dob
    val relationFirstNames = mutableSetOf<String>()

    // Pre-pass: count person-name tokens appearing across non-relation document titles
    val titleWordDocCounts = linkedMapOf<String, Int>()
    for (doc in documents) {
      if (explicitOtherRelationRegex.containsMatchIn(doc.title) || explicitOtherRelationRegex.containsMatchIn(doc.notes)) {
        continue
      }
      extractPersonTitleTokens(doc.title).distinct().forEach { tok ->
        titleWordDocCounts[tok] = (titleWordDocCounts[tok] ?: 0) + 1
        firstNameScores[tok] = (firstNameScores[tok] ?: 0) + 30
      }
    }

    for (doc in documents) {
      if (explicitOtherRelationRegex.containsMatchIn(doc.title) || explicitOtherRelationRegex.containsMatchIn(doc.notes)) {
        continue
      }
      val text = doc.extractedText
      val titleLower = doc.title.lowercase()
      val tagsLower = doc.tags.map { it.name.lowercase() }.toSet()
      val isPassport = "passport" in titleLower || "passport" in tagsLower || text.contains("P<", ignoreCase = true)
      val isPortfolio = "portfolio" in titleLower || "resume" in titleLower || "cv" in titleLower || doc.category == DocCategory.WORK

      if (isPassport) {
        val normalizedMrz = text.lines().map { it.replace(" ", "").uppercase() }.joinToString("\n")
        val m1 = mrzLine1Regex.find(normalizedMrz)
        if (m1 != null) {
          val surname = m1.groupValues[1].replace('<', ' ').trim()
          val given = m1.groupValues[2].replace('<', ' ').trim()
          val fullName = titleCaseName(listOf(given, surname).filter { it.isNotBlank() }.joinToString(" "))
          val dob =
            (mrzLine2Regex.find(normalizedMrz)?.groupValues?.getOrNull(4)
              ?: mrzLine2LooseRegex.find(normalizedMrz)?.groupValues?.getOrNull(3))
              ?.let { formatMrzDate(it, isExpiry = false) }
          val words = fullName.lowercase().split(" ").filter { it.length >= 3 }
          val titleSupportBonus = words.sumOf { w -> (titleWordDocCounts[w] ?: 0) * 35 }
          fullNameCandidates += Triple(fullName, 120 + titleSupportBonus, dob)
          words.firstOrNull()?.let { fn ->
            firstNameScores[fn] = (firstNameScores[fn] ?: 0) + 100
          }
        }
      }

      if (isPortfolio) {
        val stripped =
          doc.title.replace(Regex("\\b(technical|portfolio|resume|cv|updated)\\b", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (looksLikePersonName(stripped) && stripped.split(" ").size in 2..3) {
          val clean = titleCaseName(stripped)
          fullNameCandidates += Triple(clean, 70, null)
          clean.lowercase().split(" ").firstOrNull()?.let { fn ->
            firstNameScores[fn] = (firstNameScores[fn] ?: 0) + 50
          }
        }
      }

      // Record father/mother/spouse names as relation names (so we never confuse Father's PAN/Aadhaar)
      extractLabeledLineValue(text, listOf("Father's Name", "Fathers Name", "Father Name", "Mother's Name", "Husband's Name"))?.let { rel ->
        rel.trim().split(Regex("\\s+")).firstOrNull()?.lowercase()?.takeIf { it.length >= 3 && it.all { c -> c.isLetter() } }?.let {
          relationFirstNames += it
        }
      }
      Regex("\\b(?:S/O|D/O|W/O)\\s*[:\\-]?\\s*([A-Za-z]+)", RegexOption.IGNORE_CASE).find(text)?.groupValues?.getOrNull(1)?.let { rel ->
        if (rel.length >= 3) relationFirstNames += rel.lowercase()
      }
    }

    val bestFull = fullNameCandidates.maxByOrNull { it.second }
    val inferredFullName = bestFull?.first
    val fullTokens = inferredFullName?.lowercase()?.split(" ")?.filter { it.length >= 3 }.orEmpty()
    val firstName =
      fullTokens.firstOrNull()
        ?: firstNameScores.entries
          .filter { it.value >= 55 && it.key !in relationFirstNames }
          .maxByOrNull { it.value }
          ?.key
    val lastName = if (fullTokens.size >= 2) fullTokens.last() else null
    val allOwnerTokens = (fullTokens + listOfNotNull(firstName)).toSet()
    val effectiveRelationNames = relationFirstNames - setOfNotNull(firstName)

    val ownerDob =
      bestFull?.third
        ?: documents.asSequence()
          .filter { doc ->
            !explicitOtherRelationRegex.containsMatchIn(doc.title) &&
              (firstName == null || doc.title.lowercase().contains(firstName) || doc.extractedText.lowercase().contains(firstName))
          }
          .mapNotNull { doc ->
            dobLabeledRegex.find(doc.extractedText)?.groupValues?.getOrNull(1)?.replace('-', '/')
          }
          .firstOrNull()

    val birthYear = ownerDob?.takeLast(4)?.takeIf { it.all(Char::isDigit) }

    return OwnerIdentity(
      fullName = inferredFullName,
      firstName = firstName,
      lastName = lastName,
      allNameTokens = allOwnerTokens,
      dob = ownerDob,
      birthYear = birthYear,
      knownRelationFirstNames = effectiveRelationNames,
    )
  }

  private fun assessDocumentOwnership(doc: DocumentItem, owner: OwnerIdentity): OwnershipLevel {
    val titleNotes = "${doc.title}\n${doc.notes}"
    if (explicitOtherRelationRegex.containsMatchIn(titleNotes)) {
      return OwnershipLevel.OTHER_PERSON
    }

    val text = doc.extractedText
    val titleLower = doc.title.lowercase()
    val tagsLower = doc.tags.map { it.name.lowercase() }.toSet()

    val isIdentityLike =
      doc.category == DocCategory.IDENTITY ||
        "passport" in titleLower ||
        "passport" in tagsLower ||
        "aadhaar" in titleLower ||
        "adhaar" in titleLower ||
        "aadhar" in titleLower ||
        "aadhaar" in tagsLower ||
        Regex("\\bpan\\b", RegexOption.IGNORE_CASE).containsMatchIn(doc.title) ||
        "pan" in tagsLower ||
        "driving" in titleLower ||
        "voter" in titleLower ||
        "insurance" in titleLower

    val titleTokens = extractPersonTitleTokens(doc.title)
    val ownerFirst = owner.firstName
    val titleMentionsOwner = ownerFirst != null && ownerFirst in titleTokens

    // If title explicitly carries a relation person's name (e.g. "PAN Rajendra", "Rajendra Aadhaar") without owner's first name -> reject
    if (!titleMentionsOwner && titleTokens.any { it in owner.knownRelationFirstNames }) {
      return OwnershipLevel.OTHER_PERSON
    }

    // If an ID/Insurance document title contains another person's name (e.g. "Manisha Aadhaar", "Madhura Aadhaar") -> reject
    if (isIdentityLike && ownerFirst != null && titleTokens.any { it !in owner.allNameTokens }) {
      return OwnershipLevel.OTHER_PERSON
    }

    // Cross-check DOB inside OCR text on Identity docs
    val docDob = extractDocumentDob(text)
    val docYear = docDob?.takeLast(4) ?: yobRegex.find(text)?.groupValues?.getOrNull(1)
    if (owner.dob != null && docDob != null && docDob != owner.dob) {
      return OwnershipLevel.OTHER_PERSON
    }
    if (owner.birthYear != null && docYear != null && docYear != owner.birthYear) {
      return OwnershipLevel.OTHER_PERSON
    }

    val holderOnlyText =
      text.lines()
        .filterNot { line -> relationLineRegex.containsMatchIn(line) }
        .joinToString("\n")
        .lowercase()

    val textMentionsOwner =
      ownerFirst != null &&
        Regex("\\b${Regex.escape(ownerFirst)}\\b", RegexOption.IGNORE_CASE).containsMatchIn(holderOnlyText)

    val dobMatchesOwner = owner.dob != null && docDob == owner.dob

    if (titleMentionsOwner || textMentionsOwner || dobMatchesOwner) {
      return OwnershipLevel.OWNER_VERIFIED
    }

    // If owner is clearly established and this readable ID card doesn't mention owner or matching DOB, check if another person's holder name appears
    if (isIdentityLike && ownerFirst != null && text.length >= 25) {
      val labeledHolder =
        extractLabeledLineValue(text, listOf("Name", "Applicant Name"))
          ?.lowercase()
          ?.split(Regex("\\s+"))
          ?.firstOrNull()
      if (labeledHolder != null && labeledHolder.length >= 3 && labeledHolder != ownerFirst && labeledHolder !in owner.allNameTokens) {
        return OwnershipLevel.OTHER_PERSON
      }
      // If a known relation name (e.g. Rajendra) appears outside relation lines on an ID card where owner's first name is missing -> reject
      if (owner.knownRelationFirstNames.any { rel ->
          Regex("\\b${Regex.escape(rel)}\\b", RegexOption.IGNORE_CASE).containsMatchIn(holderOnlyText)
        }
      ) {
        return OwnershipLevel.OTHER_PERSON
      }
    }

    return OwnershipLevel.OWNER_PROBABLE
  }

  private fun extractPersonTitleTokens(title: String): List<String> {
    return title.lowercase()
      .split(Regex("[^a-z]+"))
      .filter { tok -> tok.length >= 3 && tok !in titleStopwords }
  }

  private fun extractDocumentDob(text: String): String? {
    dobLabeledRegex.find(text)?.groupValues?.getOrNull(1)?.let { return it.replace('-', '/') }
    val normalizedMrz = text.lines().map { it.replace(" ", "").uppercase() }.joinToString("\n")
    val mrzDob =
      mrzLine2Regex.find(normalizedMrz)?.groupValues?.getOrNull(4)
        ?: mrzLine2LooseRegex.find(normalizedMrz)?.groupValues?.getOrNull(3)
    return mrzDob?.let { formatMrzDate(it, isExpiry = false) }
  }

  private fun isPersonalPanMatchingOwner(pan: String, owner: OwnerIdentity): Boolean {
    if (pan.length != 10 || pan[3] != 'P') return false
    val last = owner.lastName ?: return true
    return pan[4].lowercaseChar() == last.first()
  }

  fun isValidVerhoeff(num: String): Boolean {
    if (num.isEmpty() || !num.all { it.isDigit() }) return false
    var c = 0
    for (i in num.indices) {
      val digit = num[num.length - 1 - i] - '0'
      c = VERHOEFF_D[c][VERHOEFF_P[i % 8][digit]]
    }
    return c == 0
  }

  private fun computeMrzCheckDigit(field: String): Char {
    val weights = intArrayOf(7, 3, 1)
    var sum = 0
    for (i in field.indices) {
      val ch = field[i]
      val v =
        when (ch) {
          in '0'..'9' -> ch - '0'
          in 'A'..'Z' -> ch - 'A' + 10
          '<' -> 0
          else -> 0
        }
      sum += v * weights[i % 3]
    }
    return ('0'.code + (sum % 10)).toChar()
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
    val explicitAddressIdx = lines.indexOfFirst { it.contains("Address", ignoreCase = true) }
    val startIdx =
      if (explicitAddressIdx >= 0) {
        explicitAddressIdx
      } else {
        lines.indexOfFirst {
          it.startsWith("S/O", ignoreCase = true) ||
            it.startsWith("D/O", ignoreCase = true) ||
            it.startsWith("W/O", ignoreCase = true) ||
            it.startsWith("C/O", ignoreCase = true)
        }
      }
    if (startIdx < 0) return null
    val collected = mutableListOf<String>()
    for (i in startIdx until minOf(startIdx + 6, lines.size)) {
      val clean = lines[i].replace(Regex("^Address\\s*[:\\-]?\\s*", RegexOption.IGNORE_CASE), "").trim()
      if (clean.isBlank() || aadhaarRegex.containsMatchIn(clean) || vidRegex.containsMatchIn(clean)) continue
      collected += clean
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

  private val VERHOEFF_D =
    arrayOf(
      intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9),
      intArrayOf(1, 2, 3, 4, 0, 6, 7, 8, 9, 5),
      intArrayOf(2, 3, 4, 0, 1, 7, 8, 9, 5, 6),
      intArrayOf(3, 4, 0, 1, 2, 8, 9, 5, 6, 7),
      intArrayOf(4, 0, 1, 2, 3, 9, 5, 6, 7, 8),
      intArrayOf(5, 9, 8, 7, 6, 0, 4, 3, 2, 1),
      intArrayOf(6, 5, 9, 8, 7, 1, 0, 4, 3, 2),
      intArrayOf(7, 6, 5, 9, 8, 2, 1, 0, 4, 3),
      intArrayOf(8, 7, 6, 5, 9, 3, 2, 1, 0, 4),
      intArrayOf(9, 8, 7, 6, 5, 4, 3, 2, 1, 0),
    )

  private val VERHOEFF_P =
    arrayOf(
      intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9),
      intArrayOf(1, 5, 7, 6, 2, 8, 3, 0, 9, 4),
      intArrayOf(5, 8, 0, 3, 7, 9, 6, 1, 4, 2),
      intArrayOf(8, 9, 1, 6, 0, 4, 3, 5, 2, 7),
      intArrayOf(9, 4, 5, 3, 1, 2, 6, 8, 7, 0),
      intArrayOf(4, 2, 8, 6, 5, 7, 3, 9, 0, 1),
      intArrayOf(2, 7, 9, 3, 8, 0, 6, 4, 1, 5),
      intArrayOf(7, 0, 4, 6, 9, 1, 3, 2, 5, 8),
    )
}
