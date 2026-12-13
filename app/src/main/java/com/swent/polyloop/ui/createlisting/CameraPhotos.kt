// Made with Claude.

package com.swent.polyloop.ui.createlisting

import android.content.pm.PackageManager
import android.util.Size
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import com.swent.polyloop.model.listing.Listing
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Folder inside the app's files directory where the in-app camera saves its photos, listing and
 * profile photos alike (the files are named `listing_*.jpg` either way). Keeping them in one folder
 * lets [deleteStalePhotos] remove a profile photo left behind, as it does for listings.
 */
internal const val LISTING_PHOTOS_DIR = "listing_photos"

/** Long side of the size listing photos are shot at, in pixels (4:3). */
internal const val PHOTO_LONG_SIDE_PX = 1440

/** Short side of the size listing photos are shot at, in pixels (4:3). */
internal const val PHOTO_SHORT_SIDE_PX = 1080

/** JPEG quality of listing photos, from 1 to 100. */
internal const val PHOTO_JPEG_QUALITY = 80

/**
 * Photo files older than this (24 hours) are leftovers from an app killed mid-form. They are
 * deleted once, when the camera opens, except the photos the open form still holds.
 */
internal const val STALE_PHOTO_AGE_MS = 24L * 60 * 60 * 1000

/** How long the white flash takes to fade out after each photo is saved, in milliseconds. */
internal const val FLASH_DURATION_MS = 150

/**
 * The flash's opacity when it starts: white at 60% over the preview, under the controls (Figma
 * frame 29b). It stays there for [FLASH_HOLD_FRAMES] frames, then fades to 0 in
 * [FLASH_DURATION_MS].
 */
internal const val FLASH_ALPHA = 0.6f

/**
 * How many frames the flash is drawn at full strength before its fade starts. The fade is timed, so
 * a slow device that drops frames could skip all of it; these frames make sure it is seen.
 */
internal const val FLASH_HOLD_FRAMES = 2

/** How big the count grows, compared with its size at rest, when it goes up. */
internal const val COUNT_GROWTH_SCALE = 1.3f

/** How long the count takes to grow and shrink back, in milliseconds. */
internal const val COUNT_GROWTH_MS = 300

/**
 * The size the camera shoots listing photos at: [PHOTO_LONG_SIDE_PX] x [PHOTO_SHORT_SIDE_PX] in
 * 4:3, or the closest size the camera offers, below it first, so a photo never gets bigger than
 * asked unless nothing smaller exists.
 *
 * @return the selector to give the camera's image capture, with a 4:3 aspect ratio.
 */
internal fun photoResolutionSelector(): ResolutionSelector =
    ResolutionSelector.Builder()
        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
        .setResolutionStrategy(
            ResolutionStrategy(
                Size(PHOTO_LONG_SIDE_PX, PHOTO_SHORT_SIDE_PX),
                ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER,
            )
        )
        .build()

/**
 * Deletes the photo file at [uri]. Only a `file:` URI whose file sits directly in a folder named
 * [LISTING_PHOTOS_DIR] is deleted (the path is resolved first, so `..` cannot escape the folder);
 * anything else is left alone. A missing file or a malformed [uri] is ignored; it never throws.
 *
 * @param uri the photo's location as a URI string, such as `file:///data/.../listing_photos/a.jpg`.
 * @return true only if a file was deleted.
 */
internal fun deletePhotoFile(uri: String): Boolean = runCatching {
  val parsed = URI(uri)
  if (parsed.scheme != "file") return@runCatching false
  val file = File(parsed.path).canonicalFile
  file.parentFile?.name == LISTING_PHOTOS_DIR && file.delete()
}
    .getOrDefault(false)

/**
 * Deletes the files of photos taken with the in-app camera, off the main thread, for the ViewModels
 * that hold them until they are saved (Create listing, Edit profile).
 *
 * Each deletion runs on [scope], which belongs to this deleter, not to a ViewModel's
 * `viewModelScope`: clearing a ViewModel cancels its `viewModelScope` before `onCleared` runs, and
 * the photos the screen still holds must be deleted there. [scope] is never cancelled: each job is
 * one deletion and ends by itself.
 *
 * @param deletePhoto deletes the photo file at a `file:` URI; production uses [deletePhotoFile].
 * @param scope where the deletions run. Production uses a [SupervisorJob] on [Dispatchers.IO];
 *   tests pass a scope on a test dispatcher to control when they run.
 */
class PhotoFileDeleter(
    private val deletePhoto: (uri: String) -> Unit = ::deletePhotoFile,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
  /**
   * Deletes the photo file at [uri] on [scope]. It also works from a ViewModel's `onCleared`.
   *
   * @param uri the `file:` URI of the photo to delete.
   */
  fun delete(uri: String) {
    scope.launch { deletePhoto(uri) }
  }
}

/**
 * A new, unique JPEG file in [photosDir], which is created if needed. The name holds the time of
 * the shot and a random id, so two shots in the same millisecond never share a file. Files older
 * than [STALE_PHOTO_AGE_MS] are deleted by [deleteStalePhotos], not here.
 *
 * @param photosDir the folder the new file goes in; created if it does not exist.
 * @param nowMillis the time of the shot in milliseconds, used in the name.
 * @param id a random id that makes the name unique.
 * @return the new file, which does not exist yet.
 * @throws IOException if [photosDir] does not exist and cannot be created.
 */
internal fun newPhotoFile(
    photosDir: File,
    nowMillis: Long = System.currentTimeMillis(),
    id: UUID = UUID.randomUUID(),
): File {
  // isDirectory again: mkdirs is false too when another call created the folder meanwhile.
  if (!photosDir.mkdirs() && !photosDir.isDirectory) throw IOException("Cannot create $photosDir")
  return File(photosDir, "listing_${nowMillis}_$id.jpg")
}

/**
 * Deletes the files in [photosDir] last modified more than [STALE_PHOTO_AGE_MS] before [nowMillis],
 * except the ones in [keep]. Each file goes through [deletePhotoFile], so only files directly
 * inside a folder named [LISTING_PHOTOS_DIR] are ever deleted; in any other folder nothing is.
 * Never throws. It lists and deletes files, so call it off the main thread.
 *
 * [keep] exists because a form can stay open longer than [STALE_PHOTO_AGE_MS] while the app is
 * alive (Create listing, or Edit profile before "Save"): its photos are then old but still needed,
 * and deleting them would make the upload fail.
 *
 * @param photosDir the folder to clean; a missing or empty folder is fine (it is not created).
 * @param nowMillis the current time in milliseconds, to compare with each file's last change.
 * @param keep the photos a form still holds, as `file:` URIs; they are never deleted. A URI that is
 *   not a `file:` URI keeps nothing.
 */
internal fun deleteStalePhotos(
    photosDir: File,
    nowMillis: Long,
    keep: Collection<String> = emptyList(),
) {
  runCatching {
    val kept = keep.mapNotNull(::canonicalPhotoFile).toSet()
    photosDir
        .listFiles()
        ?.filter { nowMillis - it.lastModified() > STALE_PHOTO_AGE_MS }
        ?.filter { it.canonicalFile !in kept }
        ?.forEach { deletePhotoFile(it.toURI().toString()) }
  }
}

/**
 * The file a `file:` [uri] points to, with its path resolved, or null for any other or malformed
 * URI.
 *
 * @param uri the photo's location as a URI string.
 * @return the resolved file, or null.
 */
private fun canonicalPhotoFile(uri: String): File? = runCatching {
  File(URI(uri)).canonicalFile
}
    .getOrNull()

/**
 * True when the shutter may be used: a shot is not already being saved or flashing ([isCapturing])
 * and a photo still fits (fewer than [maxPhotos] taken).
 */
internal fun canTakePhoto(
    photoCount: Int,
    isCapturing: Boolean,
    maxPhotos: Int = Listing.MAX_PHOTOS,
): Boolean = !isCapturing && photoCount < maxPhotos

/** True when no more photo fits, so the camera closes by itself once the last flash is over. */
internal fun shouldCloseCamera(photoCount: Int, maxPhotos: Int = Listing.MAX_PHOTOS): Boolean =
    photoCount >= maxPhotos

/** Which of the phone's cameras the in-app camera shoots with. */
enum class CameraLens {
  /** The camera facing away from the screen: listing and condition photos. */
  BACK,

  /** The camera facing the user, for selfies: the profile photo. */
  FRONT;

  /** The other camera, the one the switch button turns to. */
  fun other(): CameraLens = if (this == BACK) FRONT else BACK
}

/**
 * The cameras the phone has, from the features it declares: [PackageManager.FEATURE_CAMERA] is a
 * camera facing away from the screen, [PackageManager.FEATURE_CAMERA_FRONT] one facing the user.
 *
 * @param hasFeature whether the phone declares a feature, such as
 *   [PackageManager.hasSystemFeature].
 */
internal fun availableLenses(hasFeature: (String) -> Boolean): Set<CameraLens> = buildSet {
  if (hasFeature(PackageManager.FEATURE_CAMERA)) add(CameraLens.BACK)
  if (hasFeature(PackageManager.FEATURE_CAMERA_FRONT)) add(CameraLens.FRONT)
}

/**
 * The camera to open on: [wanted], unless the phone lacks it and has the other one. A phone with
 * only a back camera thus still takes a profile photo. With no camera at all, [wanted], which then
 * fails to start and shows the camera's error.
 *
 * @param wanted the camera the caller opens on.
 * @param lenses the cameras the phone has, from [availableLenses].
 */
internal fun startLens(wanted: CameraLens, lenses: Set<CameraLens>): CameraLens =
    if (wanted !in lenses && wanted.other() in lenses) wanted.other() else wanted
