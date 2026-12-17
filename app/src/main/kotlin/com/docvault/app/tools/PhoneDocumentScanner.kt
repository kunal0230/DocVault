package com.docvault.app.tools

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.docvault.app.data.ClassificationResult
import com.docvault.app.data.DocCategory
import com.docvault.app.data.DocumentClassifier
import com.docvault.app.data.DocumentItem
import com.docvault.app.data.DocumentNameHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import kotlin.math.roundToInt

data class SuggestedPhoneDoc(
  val id: String,
  val file: File?,
  val contentUri: Uri?,
  val displayName: String,
  val relativeFolder: String,
  val mimeType: String,
  val sizeBytes: Long,
  val modifiedAtMs: Long,
  val classified: ClassificationResult,
  val confidenceScore: Int,
  val ocrText: String = "",
  val ocrVerified: Boolean = false,
  val duplicateMatchReason: String? = null,
) {
  val isPdf: Boolean get() = mimeType.equals("application/pdf", ignoreCase = true)
  val isAlreadyInVault: Boolean get() = !duplicateMatchReason.isNullOrBlank()
}

data class PhoneScanProgress(
  val message: String,
  val processed: Int = 0,
  val total: Int = 0,
)

data class PhoneScanSummary(
  val suggestions: List<SuggestedPhoneDoc>,
  val alreadyInVault: List<SuggestedPhoneDoc> = emptyList(),
  val scannedCount: Int,
  val ocrScannedCount: Int = 0,
  val skippedAlreadyInVault: Int,
  val hasAllFilesAccess: Boolean,
)

object PhoneDocHeuristics {
  private val docNameKeywords =
    Regex(
      "\\b(aadhaar|aadhar|adhaar|adhar|eaadhaar|e-?aadhaar|uidai|" +
        "pan|pancard|epan|e-?pan|nsdl|utiitsl|" +
        "passport|voter|epic|ration|abha|apaar|eshram|e-?shram|oci|pio|" +
        "emirates|green\\s*card|brp|residence\\s*permit|aufenthaltstitel|ssn|national\\s*id|" +
        "licen[cs]e|driving|learner|idp|parivahan|sarathi|" +
        "domicile|birth|marriage|death|caste|income|ews|creamy|bonafide|character|pcc|gazette|living|solvency|" +
        "marksheet|mark\\s*sheet|marksheets|degree|convocation|provisional|diploma|transcript|transfer|migration|passing|" +
        "10th|12th|ssc|hsc|cbse|icse|semester|aps|testas|ielts|toefl|gre|gmat|sat|pte|duolingo|scorecard|hall\\s*ticket|admit|" +
        "resume|cv|curriculum|portfolio|offer|experience|relieving|payslip|pay\\s*slip|salary|appointment|confirmation|internship|appraisal|nda|epf|uan|esic|gst|gstin|udyam|msme|gumasta|" +
        "ticket|e-?ticket|boarding|pnr|flight|irctc|railway|visa|schengen|vfs|itinerary|hotel|sponsorship|verpflichtungserkl|" +
        "insurance|policy|mediclaim|lic|" +
        "bank|statement|passbook|cheque|hdfc|icici|sbi|axis|kotak|fd|fixed\\s*deposit|ppf|nps|pran|demat|cdsl|mutual\\s*fund|cibil|loan|sperrkonto|blocked|expatrio|fintiba|coracle|forex|" +
        "itr|form16|form\\s*16|26as|ais|tis|tds|challan|tax|steuer|" +
        "invoice|receipt|bill|warranty|electricity|msedcl|bescom|broadband|wifi|water\\s*bill|gas\\s*bill|" +
        "rent|rental|lease|agreement|deed|registry|satbara|7/12|khata|encumbrance|allotment|possession|property|affidavit|notary|attorney|kyc|wohnrechtsvereinbarung|" +
        "scan|scanned|doc|document|rc|puc|fastag|pollution|vaccination|vaccine|cowin|prescription|pathology|lab\\s*report|xray|x-?ray|mri|ultrasound|discharge|medical|rtpcr)\\b",
      RegexOption.IGNORE_CASE,
    )

  private val docBodyStrongSignals =
    Regex(
      "\\b(uidai|unique\\s*identification\\s*authority|mera\\s*aadhaar|" +
        "permanent\\s*account\\s*number|income\\s*tax\\s*department|e-?pan\\s*card|" +
        "republic\\s*of\\s*india|ministry\\s*of\\s*external\\s*affairs|passport\\s*no|" +
        "election\\s*commission\\s*of\\s*india|elector\\s*photo\\s*identity|" +
        "driving\\s*licen[cs]e|transport\\s*department|sarathi|parivahan|" +
        "certificate\\s*of\\s*domicile|tehsildar|sub\\s*divisional\\s*magistrate|" +
        "akademische\\s*pr[uü]fstelle|test\\s*report\\s*form|british\\s*council|" +
        "statement\\s*of\\s*marks|cgpa|sgpa|provisional\\s*certificate|convocation|" +
        "bank\\s*statement|ifsc\\s*code|opening\\s*balance|closing\\s*balance|micr\\s*code|" +
        "income\\s*tax\\s*return|assessment\\s*year|form\\s*no\\.?\\s*16|form\\s*26as|" +
        "boarding\\s*pass|pnr\\s*number|irctc|booking\\s*reference|schengen|" +
        "tax\\s*invoice|gstin|total\\s*payable|policy\\s*number|sum\\s*insured|" +
        "rental\\s*agreement|leave\\s*and\\s*license|sale\\s*deed|vaccination\\s*certificate|cowin|" +
        "offer\\s*of\\s*employment|salary\\s*slip|relieving\\s*letter|sperrkonto)\\b",
      RegexOption.IGNORE_CASE,
    )

  private val panPattern = Regex("\\b[A-Z]{5}[0-9]{4}[A-Z]\\b")
  private val aadhaarPattern = Regex("(?<!\\d)\\d{4}[\\s-]\\d{4}[\\s-]\\d{4}(?!\\d)")
  private val mrzPattern = Regex("P<[A-Z]{3}[A-Z<]+")
  private val ifscPattern = Regex("\\b[A-Z]{4}0[A-Z0-9]{6}\\b")
  private val gstinPattern = Regex("\\b\\d{2}[A-Z]{5}\\d{4}[A-Z][1-9A-Z]Z[0-9A-Z]\\b")

  private val docScannerFolders =
    listOf(
      "documents", "camscanner", "adobe scan", "adobescan", "microsoft lens", "officelens",
      "docscanner", "clearscanner", "tapscanner", "vflat", "genius scan", "whatsapp documents",
      "telegram documents", "notebloc", "tinyscanner",
    )

  private val cameraOrScreenshotPrefix =
    Regex("^(img|pxl|mvimg|dsc|screenshot|snap|vid|wa\\d|photo|image)[-_ ]?\\d+", RegexOption.IGNORE_CASE)

  private val cameraSuffixTagRegex =
    Regex("\\b(action[-_ ]?pan|top[-_ ]?shot|long[-_ ]?exposure|night[-_ ]?sight|portrait|photosphere|pano|burst|hdr|raw|original|edited|mp)\\b", RegexOption.IGNORE_CASE)

  private val ignoredPathSegments =
    listOf(
      "/android/data/", "/android/obb/", "/android/media/", "/.thumbnails", "/.trash",
      "/.cache", "/cache/", "/stickers", "/whatsapp animated gifs", "/whatsapp stickers",
      "/whatsapp profile photos", "/telegram video", "/thumbnails/",
    )

  fun isIgnoredPath(pathLower: String): Boolean {
    if (pathLower.contains("/.")) return true
    return ignoredPathSegments.any { seg -> pathLower.contains(seg) }
  }

  fun hasDocumentOcrSignals(ocrText: String): Boolean {
    if (ocrText.isBlank() || ocrText.length < 24) return false
    val bodyStrongCount = docBodyStrongSignals.findAll(ocrText).count()
    if (bodyStrongCount >= 1) return true
    if (panPattern.containsMatchIn(ocrText) &&
      Regex("income\\s*tax|permanent\\s*account|govt|government", RegexOption.IGNORE_CASE)
        .containsMatchIn(ocrText)
    ) {
      return true
    }
    if (mrzPattern.containsMatchIn(ocrText)) return true
    if (gstinPattern.containsMatchIn(ocrText)) return true
    if (ifscPattern.containsMatchIn(ocrText) &&
      Regex("bank|account|statement|branch|cheque|ifsc", RegexOption.IGNORE_CASE).containsMatchIn(ocrText)
    ) {
      return true
    }
    if (aadhaarPattern.containsMatchIn(ocrText) &&
      Regex("aadhaar|aadhar|uidai|male|female|dob|year\\s*of\\s*birth|government\\s*of\\s*india", RegexOption.IGNORE_CASE)
        .containsMatchIn(ocrText)
    ) {
      return true
    }
    val distinctKeywords =
      docNameKeywords.findAll(ocrText)
        .map { it.value.lowercase() }
        .filter { it.length >= 4 }
        .toSet()
    return distinctKeywords.size >= 4
  }

  fun isSupportedNonGifImage(mimeType: String): Boolean {
    return mimeType.startsWith("image/", ignoreCase = true) &&
      !mimeType.equals("image/gif", ignoreCase = true) &&
      !mimeType.equals("image/svg+xml", ignoreCase = true)
  }

  /**
   * Returns a confidence score >= 50 if [fileName] / [folderPath] / [ocrText] looks like an important
   * document worth suggesting, or 0 if it should be filtered out (selfies, memes, tiny icons, etc.).
   */
  fun scoreCandidate(
    fileName: String,
    folderPath: String,
    mimeType: String,
    sizeBytes: Long,
    ocrText: String = "",
  ): Int {
    if (sizeBytes < 4 * 1024L || sizeBytes > 50L * 1024L * 1024L) return 0
    val lowerName = fileName.lowercase()
    val lowerFolder = folderPath.lowercase()
    if (isIgnoredPath("$lowerFolder/$lowerName")) return 0

    val rawNormalized = fileName.replace('_', ' ').replace('-', ' ').replace('.', ' ')
    val normalizedName = rawNormalized.replace(cameraSuffixTagRegex, " ").replace(Regex("\\s+"), " ").trim()
    val isPdf = mimeType.equals("application/pdf", ignoreCase = true) || lowerName.endsWith(".pdf")
    val classified =
      DocumentClassifier.classify(
        title = normalizedName,
        fileName = fileName,
        extractedText = ocrText,
      )
    val ocrLooksLikeDoc = hasDocumentOcrSignals(ocrText)

    if (isPdf) {
      var score = 60
      if (classified.category != DocCategory.OTHER) score += 25
      if (docNameKeywords.containsMatchIn(normalizedName)) score += 15
      if (ocrLooksLikeDoc) score += 20
      if (lowerFolder.contains("download") || docScannerFolders.any { it in lowerFolder }) score += 5
      return score
    }

    if (!isSupportedNonGifImage(mimeType)) return 0

    val inScannerFolder = docScannerFolders.any { folder -> folder in lowerFolder }
    val hasKeywordInName = docNameKeywords.containsMatchIn(normalizedName)
    val looksLikeRandomCameraShot = cameraOrScreenshotPrefix.containsMatchIn(fileName)
    val hasStrongClassification =
      if (looksLikeRandomCameraShot) ocrLooksLikeDoc && classified.category != DocCategory.OTHER
      else classified.category != DocCategory.OTHER

    // Unlabeled camera shots (PXL_, IMG_, Screenshot_) MUST prove they contain document text via OCR
    if (looksLikeRandomCameraShot && !inScannerFolder && !ocrLooksLikeDoc) {
      return 0
    }
    if (!inScannerFolder && !hasKeywordInName && !hasStrongClassification && !ocrLooksLikeDoc) {
      return 0
    }

    var score = 50
    if (hasKeywordInName && !looksLikeRandomCameraShot) score += 25
    if (hasStrongClassification) score += 20
    if (ocrLooksLikeDoc) score += 25
    if (inScannerFolder) score += 15
    if (classified.category == DocCategory.IDENTITY) score += 10
    return score
  }
}

object AdvancedOcrDuplicateMatcher {

  data class DuplicateMatch(
    val matchedDoc: DocumentItem,
    val reason: String,
  )

  private data class ExtractedIds(
    val pans: Set<String>,
    val aadhaars: Set<String>,
    val passports: Set<String>,
    val voters: Set<String>,
    val dls: Set<String>,
  )

  data class VaultDocIndex(
    val doc: DocumentItem,
    val normalizedTitle: String,
    val normalizedFileName: String,
    val subtype: String?,
    val pans: Set<String>,
    val aadhaars: Set<String>,
    val passports: Set<String>,
    val voters: Set<String>,
    val dls: Set<String>,
    val tokens: Set<String>,
    val codeTokens: Set<String>,
  )

  private val panRegex = Regex("\\b([A-Z]{5}[0-9]{4}[A-Z])\\b")
  private val aadhaarRegex = Regex("(?<!\\d)(\\d{4}[\\s-]?\\d{4}[\\s-]?\\d{4})(?!\\s?\\d|\\d)")
  private val passportRegex = Regex("\\b([A-Z][0-9]{7})\\b")
  private val voterRegex = Regex("\\b([A-Z]{3}[0-9]{7})\\b")
  private val dlRegex = Regex("\\b([A-Z]{2}[-\\s]?\\d{2}[-\\s]?(?:19|20)\\d{2}[-\\s]?\\d{7})\\b")

  private val stopTokens =
    setOf(
      "the", "and", "for", "with", "from", "this", "that", "your", "you", "are", "was", "have",
      "india", "government", "govt", "republic", "date", "name", "address", "page", "number",
      "male", "female", "dob", "issue", "valid", "card", "document", "scan", "pdf", "jpg", "jpeg",
      "png", "ministry", "department", "authority", "unique", "identification", "permanent", "account",
    )

  fun buildIndex(docs: List<DocumentItem>): List<VaultDocIndex> {
    return docs.map { doc ->
      val combined =
        listOf(doc.title, doc.docNumber.orEmpty(), doc.notes, doc.extractedText)
          .filter { it.isNotBlank() }
          .joinToString("\n")
      val ids = extractIds(combined, doc.title, doc.tags.map { it.name })
      val tokens = tokenizeMeaningful(doc.extractedText)
      VaultDocIndex(
        doc = doc,
        normalizedTitle = DocumentNameHelper.smartTitleFromFileName(doc.title).lowercase(),
        normalizedFileName = doc.fileName.lowercase(),
        subtype = inferSubtype(doc.title, doc.tags.map { it.name }, combined),
        pans = ids.pans,
        aadhaars = ids.aadhaars,
        passports = ids.passports,
        voters = ids.voters,
        dls = ids.dls,
        tokens = tokens,
        codeTokens = tokens.filterTo(mutableSetOf()) { it.length >= 5 && it.any(Char::isDigit) },
      )
    }
  }

  fun findMatch(
    indexedVault: List<VaultDocIndex>,
    candidateSha256: String?,
    candidateName: String,
    candidateSizeBytes: Long,
    candidateOcrText: String,
    candidateClassified: ClassificationResult,
  ): DuplicateMatch? {
    if (indexedVault.isEmpty()) return null

    // 1) Exact binary SHA-256 match
    if (!candidateSha256.isNullOrBlank()) {
      indexedVault.firstOrNull { it.doc.sha256.equals(candidateSha256, ignoreCase = true) }?.let { hit ->
        return DuplicateMatch(hit.doc, "Exact file already in Vault ('${hit.doc.title}')")
      }
    }

    val candidateTokens = tokenizeMeaningful(candidateOcrText)
    val candidateCodes = candidateTokens.filterTo(mutableSetOf()) { it.length >= 5 && it.any(Char::isDigit) }
    val candidateIds =
      extractIds(
        text = listOf(candidateName, candidateClassified.extractedDocNumber.orEmpty(), candidateOcrText).joinToString("\n"),
        title = candidateClassified.suggestedTitle ?: candidateName,
        tags = candidateClassified.suggestedTags,
      )
    val candidateSubtype =
      inferSubtype(
        candidateClassified.suggestedTitle ?: candidateName,
        candidateClassified.suggestedTags,
        "$candidateName\n$candidateOcrText",
      )

    for (entry in indexedVault) {
      val jaccard = computeJaccard(candidateTokens, entry.tokens)
      val containment = computeContainment(candidateTokens, entry.tokens)
      val allowIdOnlyMatch =
        when {
          entry.subtype != null && candidateSubtype != null -> entry.subtype == candidateSubtype
          entry.subtype != null || candidateSubtype != null -> jaccard >= 0.45
          else -> jaccard >= 0.30 || containment >= 0.50
        }

      if (allowIdOnlyMatch) {
        val sharedPan = candidateIds.pans.firstOrNull { it in entry.pans }
        if (sharedPan != null) {
          return DuplicateMatch(entry.doc, "Matched PAN ${maskMiddle(sharedPan)} in '${entry.doc.title}'")
        }
        val sharedAadhaar = candidateIds.aadhaars.firstOrNull { it in entry.aadhaars }
        if (sharedAadhaar != null) {
          return DuplicateMatch(entry.doc, "Matched Aadhaar ••••${sharedAadhaar.takeLast(4)} in '${entry.doc.title}'")
        }
        val sharedPassport = candidateIds.passports.firstOrNull { it in entry.passports }
        if (sharedPassport != null) {
          return DuplicateMatch(entry.doc, "Matched Passport ${maskMiddle(sharedPassport)} in '${entry.doc.title}'")
        }
        val sharedVoter = candidateIds.voters.firstOrNull { it in entry.voters }
        if (sharedVoter != null) {
          return DuplicateMatch(entry.doc, "Matched Voter ID ${maskMiddle(sharedVoter)} in '${entry.doc.title}'")
        }
        val sharedDl = candidateIds.dls.firstOrNull { it in entry.dls }
        if (sharedDl != null) {
          return DuplicateMatch(entry.doc, "Matched Driving License in '${entry.doc.title}'")
        }
      }

      // 3) Advanced OCR content overlap check
      if (candidateTokens.size >= 8 && entry.tokens.size >= 8) {
        val sharedCodeCount = candidateCodes.count { it in entry.codeTokens }
        val sameCategory =
          candidateClassified.category != DocCategory.OTHER &&
            candidateClassified.category == entry.doc.category
        val contentMatched =
          jaccard >= 0.52 ||
            (containment >= 0.72 && sameCategory) ||
            (containment >= 0.78 && sharedCodeCount >= 2)
        if (contentMatched) {
          val pct = (maxOf(jaccard, containment) * 100.0).roundToInt().coerceIn(50, 99)
          return DuplicateMatch(entry.doc, "OCR $pct% content match with '${entry.doc.title}'")
        }
      }
    }

    // 4) Fallback smart filename + exact size match
    val smartTitle = DocumentNameHelper.smartTitleFromFileName(candidateName).lowercase()
    indexedVault.firstOrNull { entry ->
      entry.doc.fileSizeBytes == candidateSizeBytes &&
        (entry.normalizedTitle == smartTitle || entry.normalizedFileName == candidateName.lowercase())
    }?.let { hit ->
      return DuplicateMatch(hit.doc, "Same name & file size as '${hit.doc.title}'")
    }

    return null
  }

  private fun inferSubtype(title: String, tags: List<String>, text: String): String? {
    val allTags = tags.map { it.lowercase() }.toSet()
    val t = "$title ${allTags.joinToString(" ")}".lowercase()
    val body = text.lowercase()
    val combined = "$t $body"
    return when {
      Regex("\\b(itr|income\\s*tax\\s*return|assessment\\s*year|form\\s*16|form16|26as)\\b").containsMatchIn(combined) -> "TAX_RETURN"
      "pan" in allTags || Regex("\\b(pan\\s*card|epan|permanent\\s*account\\s*number)\\b").containsMatchIn(combined) -> "PAN"
      "aadhaar" in allTags || Regex("\\b(aadhaar|aadhar|adhaar|uidai|mera\\s*aadhaar)\\b").containsMatchIn(combined) -> "AADHAAR"
      "passport" in allTags || "passport" in t || "p<" in body || ("republic of india" in body && "passport" in body) -> "PASSPORT"
      "voter" in t || "epic" in t || "election commission" in body -> "VOTER"
      "driving" in t || "driving licen" in body || "sarathi" in body -> "DL"
      else -> null
    }
  }

  private fun extractIds(text: String, title: String, tags: List<String>): ExtractedIds {
    val upper = text.uppercase()
    val pans = panRegex.findAll(upper).map { it.groupValues[1] }.toSet()
    val aadhaars =
      aadhaarRegex.findAll(upper)
        .map { it.groupValues[1].replace(Regex("[\\s-]"), "") }
        .filter { digits ->
          digits.length == 12 &&
            digits.toSet().size > 2 &&
            !digits.startsWith("0000")
        }
        .toSet()

    val passportCtx =
      title.contains("passport", ignoreCase = true) ||
        tags.any { it.equals("Passport", ignoreCase = true) } ||
        upper.contains("PASSPORT") ||
        upper.contains("P<")
    val passports =
      if (passportCtx) passportRegex.findAll(upper).map { it.groupValues[1] }.toSet() else emptySet()

    val voterCtx =
      title.contains("voter", ignoreCase = true) ||
        upper.contains("ELECTION COMMISSION") ||
        upper.contains("EPIC")
    val voters =
      if (voterCtx) voterRegex.findAll(upper).map { it.groupValues[1] }.toSet() else emptySet()

    val dls =
      dlRegex.findAll(upper)
        .map { it.groupValues[1].replace(Regex("[\\s-]"), "") }
        .toSet()

    return ExtractedIds(pans = pans, aadhaars = aadhaars, passports = passports, voters = voters, dls = dls)
  }

  fun tokenizeMeaningful(text: String): Set<String> {
    if (text.isBlank()) return emptySet()
    return text.lowercase()
      .split(Regex("[^a-z0-9]+"))
      .filterTo(mutableSetOf()) { token ->
        token.length >= 3 && token !in stopTokens
      }
  }

  private fun computeJaccard(a: Set<String>, b: Set<String>): Double {
    if (a.isEmpty() || b.isEmpty()) return 0.0
    val inter = a.count { it in b }
    if (inter == 0) return 0.0
    val union = a.size + b.size - inter
    return inter.toDouble() / union.toDouble()
  }

  private fun computeContainment(a: Set<String>, b: Set<String>): Double {
    if (a.isEmpty() || b.isEmpty()) return 0.0
    val inter = a.count { it in b }
    val minSize = minOf(a.size, b.size)
    return inter.toDouble() / minSize.toDouble()
  }

  private fun maskMiddle(raw: String): String {
    if (raw.length <= 4) return "••••"
    return raw.take(2) + "•".repeat(raw.length - 4) + raw.takeLast(2)
  }
}

object PhoneDocumentScanner {

  private const val MAX_HIGH_PRIORITY_OCR = 80
  private const val MAX_GALLERY_DISCOVERY_OCR = 45

  private data class RawMediaCandidate(
    val id: String,
    val file: File?,
    val contentUri: Uri?,
    val name: String,
    val folderPath: String,
    val relativeFolder: String,
    val mimeType: String,
    val sizeBytes: Long,
    val modifiedAtMs: Long,
    val baseScore: Int,
  )

  fun requiredMediaPermission(): String {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      Manifest.permission.READ_MEDIA_IMAGES
    } else {
      Manifest.permission.READ_EXTERNAL_STORAGE
    }
  }

  fun hasMediaPermission(context: Context): Boolean {
    if (ContextCompat.checkSelfPermission(context, requiredMediaPermission()) ==
      PackageManager.PERMISSION_GRANTED
    ) {
      return true
    }
    return Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
      ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) ==
        PackageManager.PERMISSION_GRANTED
  }

  fun hasAllFilesAccess(): Boolean {
    return Environment.isExternalStorageManager()
  }

  fun buildAllFilesAccessIntent(context: Context): Intent {
    return Intent(
      Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
      Uri.parse("package:${context.packageName}"),
    )
  }

  suspend fun scanPhone(
    context: Context,
    existingDocs: List<DocumentItem>,
    onProgress: (PhoneScanProgress) -> Unit = {},
  ): PhoneScanSummary =
    withContext(Dispatchers.IO) {
      val indexedVault = AdvancedOcrDuplicateMatcher.buildIndex(existingDocs)
      val existingShaSet = existingDocs.mapNotNull { it.sha256?.lowercase() }.toSet()

      val seenKeys = mutableSetOf<String>()
      val highPriorityPool = mutableListOf<RawMediaCandidate>()
      val recentImageProbePool = mutableListOf<RawMediaCandidate>()
      var scannedCount = 0

      val allFilesAccess = hasAllFilesAccess()
      val rootStorage = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()

      onProgress(PhoneScanProgress("Scanning phone folders…"))

      fun considerMediaItem(
        file: File?,
        uri: Uri?,
        name: String,
        folderPath: String,
        mime: String,
        sizeBytes: Long,
        modifiedAtMs: Long,
      ) {
        scannedCount++
        if (sizeBytes < 4 * 1024L || sizeBytes > 50L * 1024L * 1024L) return
        val lowerName = name.lowercase()
        val lowerFolder = folderPath.lowercase()
        if (PhoneDocHeuristics.isIgnoredPath("$lowerFolder/$lowerName")) return

        val dedupeKey = file?.absolutePath ?: "${name.lowercase()}:$sizeBytes"
        if (!seenKeys.add(dedupeKey)) return

        val relFolder =
          if (rootStorage != null && folderPath.startsWith(rootStorage.absolutePath)) {
            folderPath.removePrefix(rootStorage.absolutePath).trimStart('/').ifBlank { "Internal Storage" }
          } else {
            folderPath.trim('/').ifBlank { "Phone Storage" }
          }

        val isPdf = mime.equals("application/pdf", ignoreCase = true) || lowerName.endsWith(".pdf")
        if (!isPdf) {
          if (!PhoneDocHeuristics.isSupportedNonGifImage(mime)) return
          if (file != null) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            runCatching { BitmapFactory.decodeFile(file.absolutePath, bounds) }
            if (bounds.outWidth in 1..349 && bounds.outHeight in 1..349) return
          }
        }

        val baseScore = PhoneDocHeuristics.scoreCandidate(name, folderPath, mime, sizeBytes)
        val raw =
          RawMediaCandidate(
            id = dedupeKey,
            file = file,
            contentUri = uri,
            name = name,
            folderPath = folderPath,
            relativeFolder = relFolder,
            mimeType = mime,
            sizeBytes = sizeBytes,
            modifiedAtMs = modifiedAtMs,
            baseScore = baseScore,
          )
        if (baseScore > 0) {
          highPriorityPool += raw
        } else if (!isPdf && shouldProbeRecentImageWithOcr(lowerFolder)) {
          recentImageProbePool += raw
        }
      }

      if (allFilesAccess && rootStorage != null && rootStorage.exists()) {
        walkStorageDir(rootStorage, depth = 0, maxDepth = 5) { file ->
          val mime = DocumentNameHelper.mimeTypeFromFileName(file.name)
          if (!DocumentNameHelper.isSupportedMimeType(mime)) return@walkStorageDir
          considerMediaItem(
            file = file,
            uri = null,
            name = file.name,
            folderPath = file.parentFile?.absolutePath.orEmpty(),
            mime = mime,
            sizeBytes = file.length(),
            modifiedAtMs = file.lastModified(),
          )
        }
      }

      if (hasMediaPermission(context) || allFilesAccess) {
        queryMediaStore(
          context = context,
          collectionUri = MediaStore.Files.getContentUri("external"),
          limit = 1500,
        ) { uri, name, folder, mime, size, modifiedMs, dataPath ->
          val fileObj = dataPath?.let { File(it) }?.takeIf { it.exists() && it.canRead() }
          considerMediaItem(fileObj, uri, name, folder, mime, size, modifiedMs)
        }

        queryMediaStore(
          context = context,
          collectionUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
          limit = 1500,
        ) { uri, name, folder, mime, size, modifiedMs, dataPath ->
          val fileObj = dataPath?.let { File(it) }?.takeIf { it.exists() && it.canRead() }
          considerMediaItem(fileObj, uri, name, folder, mime, size, modifiedMs)
        }
      }

      val sortedHigh =
        highPriorityPool.sortedWith(
          compareByDescending<RawMediaCandidate> { it.baseScore }
            .thenByDescending { it.modifiedAtMs },
        )
      val ocrVerifyTargets = sortedHigh.take(MAX_HIGH_PRIORITY_OCR)
      val remainderHigh = sortedHigh.drop(MAX_HIGH_PRIORITY_OCR)
      val recentImageTargets =
        recentImageProbePool
          .sortedByDescending { it.modifiedAtMs }
          .take(MAX_GALLERY_DISCOVERY_OCR)

      val totalOcrJobs = ocrVerifyTargets.size + recentImageTargets.size
      var ocrDone = 0
      val newSuggestions = mutableListOf<SuggestedPhoneDoc>()
      val alreadyInVaultDocs = mutableListOf<SuggestedPhoneDoc>()

      val recognizer = runCatching { OcrTextExtractor.createRecognizer() }.getOrNull()
      try {
        // Phase A: OCR-verify likely document files (PDFs, scanner folders, keyword-named images)
        for (raw in ocrVerifyTargets) {
          ocrDone++
          onProgress(PhoneScanProgress("Verifying with OCR ($ocrDone/$totalOcrJobs)…", ocrDone, totalOcrJobs))
          val sha = computeSha256(context, raw.file, raw.contentUri)
          if (sha != null && sha.lowercase() in existingShaSet) {
            val dup =
              AdvancedOcrDuplicateMatcher.findMatch(
                indexedVault = indexedVault,
                candidateSha256 = sha,
                candidateName = raw.name,
                candidateSizeBytes = raw.sizeBytes,
                candidateOcrText = "",
                candidateClassified = DocumentClassifier.classify(title = raw.name, fileName = raw.name),
              )
            alreadyInVaultDocs +=
              buildSuggestedDoc(
                raw = raw,
                ocrText = "",
                ocrVerified = false,
                duplicateReason = dup?.reason ?: "Exact file already in Vault",
              )
            continue
          }

          val isPdf = raw.mimeType.equals("application/pdf", ignoreCase = true) || raw.name.endsWith(".pdf", true)
          val ocrText =
            if (recognizer != null) {
              runCatching {
                OcrTextExtractor.extractQuickOcrFromFileOrUri(
                  context = context,
                  file = raw.file,
                  contentUri = raw.contentUri,
                  isPdf = isPdf,
                  recognizer = recognizer,
                )
              }.getOrDefault("")
            } else {
              ""
            }

          val finalScore =
            PhoneDocHeuristics.scoreCandidate(
              fileName = raw.name,
              folderPath = raw.folderPath,
              mimeType = raw.mimeType,
              sizeBytes = raw.sizeBytes,
              ocrText = ocrText,
            )
          val normalizedTitle = raw.name.replace('_', ' ').replace('-', ' ').replace('.', ' ')
          val classified =
            DocumentClassifier.classify(
              title = normalizedTitle,
              fileName = raw.name,
              extractedText = ocrText,
            )
          val dupMatch =
            AdvancedOcrDuplicateMatcher.findMatch(
              indexedVault = indexedVault,
              candidateSha256 = sha,
              candidateName = raw.name,
              candidateSizeBytes = raw.sizeBytes,
              candidateOcrText = ocrText,
              candidateClassified = classified,
            )

          val suggested =
            SuggestedPhoneDoc(
              id = raw.id,
              file = raw.file,
              contentUri = raw.contentUri,
              displayName = raw.name,
              relativeFolder = raw.relativeFolder,
              mimeType = raw.mimeType,
              sizeBytes = raw.sizeBytes,
              modifiedAtMs = raw.modifiedAtMs,
              classified = classified,
              confidenceScore = maxOf(finalScore, raw.baseScore),
              ocrText = ocrText,
              ocrVerified = ocrText.isNotBlank(),
              duplicateMatchReason = dupMatch?.reason,
            )
          if (dupMatch != null) {
            alreadyInVaultDocs += suggested
          } else {
            newSuggestions += suggested
          }
        }

        // Phase B: OCR-discover unlabeled camera shots / screenshots / WhatsApp images (Aadhaar, PAN, Passport, etc.)
        for (raw in recentImageTargets) {
          ocrDone++
          onProgress(PhoneScanProgress("Scanning screenshots & gallery IDs ($ocrDone/$totalOcrJobs)…", ocrDone, totalOcrJobs))
          if (recognizer == null) continue

          val ocrText =
            runCatching {
              OcrTextExtractor.extractQuickOcrFromFileOrUri(
                context = context,
                file = raw.file,
                contentUri = raw.contentUri,
                isPdf = false,
                recognizer = recognizer,
              )
            }.getOrDefault("")

          val scoreWithOcr =
            PhoneDocHeuristics.scoreCandidate(
              fileName = raw.name,
              folderPath = raw.folderPath,
              mimeType = raw.mimeType,
              sizeBytes = raw.sizeBytes,
              ocrText = ocrText,
            )
          if (scoreWithOcr <= 0) continue

          val sha = computeSha256(context, raw.file, raw.contentUri)
          val normalizedTitle = raw.name.replace('_', ' ').replace('-', ' ').replace('.', ' ')
          val classified =
            DocumentClassifier.classify(
              title = normalizedTitle,
              fileName = raw.name,
              extractedText = ocrText,
            )
          val dupMatch =
            AdvancedOcrDuplicateMatcher.findMatch(
              indexedVault = indexedVault,
              candidateSha256 = sha,
              candidateName = raw.name,
              candidateSizeBytes = raw.sizeBytes,
              candidateOcrText = ocrText,
              candidateClassified = classified,
            )
          val suggested =
            SuggestedPhoneDoc(
              id = raw.id,
              file = raw.file,
              contentUri = raw.contentUri,
              displayName = raw.name,
              relativeFolder = raw.relativeFolder,
              mimeType = raw.mimeType,
              sizeBytes = raw.sizeBytes,
              modifiedAtMs = raw.modifiedAtMs,
              classified = classified,
              confidenceScore = scoreWithOcr,
              ocrText = ocrText,
              ocrVerified = true,
              duplicateMatchReason = dupMatch?.reason,
            )
          if (dupMatch != null) {
            alreadyInVaultDocs += suggested
          } else {
            newSuggestions += suggested
          }
        }
      } finally {
        runCatching { recognizer?.close() }
      }

      // Any remaining heuristic candidates beyond MAX_HIGH_PRIORITY_OCR still get basic SHA/name dedupe
      for (raw in remainderHigh) {
        val sha = computeSha256(context, raw.file, raw.contentUri)
        val normalizedTitle = raw.name.replace('_', ' ').replace('-', ' ').replace('.', ' ')
        val classified = DocumentClassifier.classify(title = normalizedTitle, fileName = raw.name)
        val dupMatch =
          AdvancedOcrDuplicateMatcher.findMatch(
            indexedVault = indexedVault,
            candidateSha256 = sha,
            candidateName = raw.name,
            candidateSizeBytes = raw.sizeBytes,
            candidateOcrText = "",
            candidateClassified = classified,
          )
        val doc =
          SuggestedPhoneDoc(
            id = raw.id,
            file = raw.file,
            contentUri = raw.contentUri,
            displayName = raw.name,
            relativeFolder = raw.relativeFolder,
            mimeType = raw.mimeType,
            sizeBytes = raw.sizeBytes,
            modifiedAtMs = raw.modifiedAtMs,
            classified = classified,
            confidenceScore = raw.baseScore,
            ocrText = "",
            ocrVerified = false,
            duplicateMatchReason = dupMatch?.reason,
          )
        if (dupMatch != null) {
          alreadyInVaultDocs += doc
        } else {
          newSuggestions += doc
        }
      }

      val sortedNew =
        newSuggestions
          .sortedWith(
            compareByDescending<SuggestedPhoneDoc> { it.confidenceScore }
              .thenByDescending { it.modifiedAtMs },
          )
          .take(100)

      val sortedDuplicates =
        alreadyInVaultDocs
          .sortedWith(
            compareByDescending<SuggestedPhoneDoc> { it.confidenceScore }
              .thenByDescending { it.modifiedAtMs },
          )
          .take(60)

      PhoneScanSummary(
        suggestions = sortedNew,
        alreadyInVault = sortedDuplicates,
        scannedCount = scannedCount,
        ocrScannedCount = ocrDone,
        skippedAlreadyInVault = sortedDuplicates.size,
        hasAllFilesAccess = allFilesAccess,
      )
    }

  private fun buildSuggestedDoc(
    raw: RawMediaCandidate,
    ocrText: String,
    ocrVerified: Boolean,
    duplicateReason: String?,
  ): SuggestedPhoneDoc {
    val normalizedTitle = raw.name.replace('_', ' ').replace('-', ' ').replace('.', ' ')
    val classified =
      DocumentClassifier.classify(
        title = normalizedTitle,
        fileName = raw.name,
        extractedText = ocrText,
      )
    return SuggestedPhoneDoc(
      id = raw.id,
      file = raw.file,
      contentUri = raw.contentUri,
      displayName = raw.name,
      relativeFolder = raw.relativeFolder,
      mimeType = raw.mimeType,
      sizeBytes = raw.sizeBytes,
      modifiedAtMs = raw.modifiedAtMs,
      classified = classified,
      confidenceScore = raw.baseScore,
      ocrText = ocrText,
      ocrVerified = ocrVerified,
      duplicateMatchReason = duplicateReason,
    )
  }

  private fun shouldProbeRecentImageWithOcr(folderLower: String): Boolean {
    return folderLower.contains("screenshot") ||
      folderLower.contains("download") ||
      folderLower.contains("whatsapp") ||
      folderLower.contains("telegram") ||
      folderLower.contains("dcim") ||
      folderLower.contains("pictures") ||
      folderLower.contains("documents")
  }

  private fun walkStorageDir(
    dir: File,
    depth: Int,
    maxDepth: Int,
    onFile: (File) -> Unit,
  ) {
    if (depth > maxDepth || !dir.isDirectory || !dir.canRead()) return
    val nameLower = dir.name.lowercase()
    if (dir.name.startsWith(".") || nameLower == "android" && depth <= 1) return

    val children = dir.listFiles() ?: return
    for (child in children) {
      if (child.isDirectory) {
        if (!PhoneDocHeuristics.isIgnoredPath("${child.absolutePath.lowercase()}/")) {
          walkStorageDir(child, depth + 1, maxDepth, onFile)
        }
      } else if (child.isFile) {
        onFile(child)
      }
    }
  }

  private inline fun queryMediaStore(
    context: Context,
    collectionUri: Uri,
    limit: Int,
    onRow: (
      uri: Uri,
      name: String,
      folder: String,
      mime: String,
      sizeBytes: Long,
      modifiedMs: Long,
      dataPath: String?,
    ) -> Unit,
  ) {
    val projection =
      arrayOf(
        MediaStore.MediaColumns._ID,
        MediaStore.MediaColumns.DISPLAY_NAME,
        MediaStore.MediaColumns.MIME_TYPE,
        MediaStore.MediaColumns.SIZE,
        MediaStore.MediaColumns.DATE_MODIFIED,
        MediaStore.MediaColumns.RELATIVE_PATH,
        MediaStore.MediaColumns.DATA,
      )
    val sortOrder = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
    runCatching {
      context.contentResolver.query(collectionUri, projection, null, null, sortOrder)?.use { cursor ->
        val idCol = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
        val nameCol = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
        val mimeCol = cursor.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
        val sizeCol = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
        val modCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
        val relCol = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
        val dataCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)

        var seen = 0
        while (cursor.moveToNext() && seen < limit) {
          seen++
          val id = if (idCol >= 0) cursor.getLong(idCol) else continue
          val name = if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else continue
          if (name.isBlank()) continue
          val rawMime = if (mimeCol >= 0) cursor.getString(mimeCol) else null
          val mime =
            if (DocumentNameHelper.isSupportedMimeType(rawMime)) rawMime!!
            else DocumentNameHelper.mimeTypeFromFileName(name)
          if (!DocumentNameHelper.isSupportedMimeType(mime)) continue

          val size = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L
          val modifiedMs = (if (modCol >= 0) cursor.getLong(modCol) else 0L) * 1000L
          val relPath = if (relCol >= 0) cursor.getString(relCol).orEmpty() else ""
          val dataPath = if (dataCol >= 0) cursor.getString(dataCol) else null
          val folder = dataPath?.let { File(it).parentFile?.absolutePath } ?: relPath
          val itemUri = ContentUris.withAppendedId(collectionUri, id)
          onRow(itemUri, name, folder, mime, size, modifiedMs, dataPath)
        }
      }
    }
  }

  private fun computeSha256(context: Context, file: File?, uri: Uri?): String? {
    return runCatching {
      val digest = MessageDigest.getInstance("SHA-256")
      val buf = ByteArray(16 * 1024)
      val stream =
        when {
          file != null && file.exists() && file.canRead() -> file.inputStream()
          uri != null -> context.contentResolver.openInputStream(uri)
          else -> null
        } ?: return null
      stream.use { input ->
        while (true) {
          val read = input.read(buf)
          if (read <= 0) break
          digest.update(buf, 0, read)
        }
      }
      digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()
  }
}
