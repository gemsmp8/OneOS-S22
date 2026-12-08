package com.fahadali.oneos.core.model

/**
 * Free space a session needs (gate G9, docs/app/DESIGN.md section 4.3, AA17).
 * Staging: the image's unpacked size + its files + 8 GiB staged data + 1 GiB
 * logs + 2 GiB margin (the downloaded .gz is already on disk). At launch the
 * image is staged, so only data + logs + margin ([LAUNCH_BYTES]) must be free.
 */
object SpaceRule {
    const val GIB: Long = 1L shl 30

    /** The Find N6 image: the device report's size when no profile matches. */
    const val TYPICAL_IMAGE_BYTES: Long = 10_276_003_840L
    const val STAGED_DATA_BYTES: Long = 8 * GIB
    const val LOGS_BYTES: Long = 1 * GIB
    const val MARGIN_BYTES: Long = 2 * GIB

    /** Free at launch: data + logs + margin, 11 GiB. */
    const val LAUNCH_BYTES: Long = STAGED_DATA_BYTES + LOGS_BYTES + MARGIN_BYTES

    /** Margin when the guest data is already staged: nothing new is written but the session's logs. */
    const val STAGED_MARGIN_BYTES: Long = 1 * GIB

    /** Max one incoming file coexisting with its old copy during atomic replacement. */
    const val REPLACEMENT_PEAK_BYTES: Long = 256L * 1024 * 1024

    /** Free at launch when the system is already set up with its data: logs + margin, 2 GiB. */
    const val LAUNCH_STAGED_BYTES: Long = LOGS_BYTES + STAGED_MARGIN_BYTES

    /** Free needed to switch: [LAUNCH_STAGED_BYTES] when the guest's data is already in the stage, else [LAUNCH_BYTES]. */
    fun launch(dataStaged: Boolean): Long = if (dataStaged) LAUNCH_STAGED_BYTES else LAUNCH_BYTES

    /** An image of [imageBytes] + data + logs + margin (the probe builds' rule, files not counted). */
    fun required(imageBytes: Long = TYPICAL_IMAGE_BYTES): Long = imageBytes + LAUNCH_BYTES

    /**
     * To stage [image] with [set]: unpacked image + files + data + logs + margin. [keepsData]: an update that keeps the
     * system's apps and data (the stage's own system.raw reused, its data already on the phone) writes no new data, so
     * logs + margin only, as a switch of a set-up system (0.5.21; a ColorOS update asked for 27.4 GB, 8 GB of it data).
     */
    fun hasReusableSet(stage: StageState?, profileId: String, imageId: String, setId: String): Boolean {
        val marker = stage?.marker ?: return false
        return stage.filesVerified && marker.profileId == profileId && marker.imageId == imageId && marker.setId == setId
    }

    fun toStage(
        image: ImageRef, set: PackageSet?, keepsData: Boolean = false,
        packageBytes: Long? = null, reusesVerifiedSet: Boolean = false,
    ): Long = image.rawBytes + when {
        set == null -> 0L
        reusesVerifiedSet -> REPLACEMENT_PEAK_BYTES
        packageBytes != null -> packageBytes.coerceAtLeast(0L)
        else -> set.approxBytes
    } + launch(keepsData)

    /** Remaining compressed bytes + extracted raw + set + guest data/logs/margin. Existing gzip bytes already occupy /data. */
    fun downloadAndStage(
        image: ImageRef, set: PackageSet?, existingCompressedBytes: Long, keepsData: Boolean = false,
        packageBytes: Long? = null, reusesVerifiedSet: Boolean = false,
    ): Long = (image.gzBytes - existingCompressedBytes.coerceIn(0L, image.gzBytes)).coerceAtLeast(0L) +
        toStage(image, set, keepsData, packageBytes, reusesVerifiedSet)
}
