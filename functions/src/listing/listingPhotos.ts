// Made with Claude.

import { getStorage } from "firebase-admin/storage";
import { logger } from "firebase-functions/v2";

/** The Cloud Storage files a deleted listing's photos are in. Tests pass a fake. */
export interface PhotoFiles {
  /** The paths of the files whose path starts with [prefix]. */
  list(prefix: string): Promise<string[]>;
  /** Deletes the file at [path]; a file already gone is not an error. */
  delete(path: string): Promise<void>;
}

/** The files of the project's default bucket. */
export function bucketFiles(): PhotoFiles {
  const bucket = getStorage().bucket();
  return {
    list: async (prefix) => (await bucket.getFiles({ prefix }))[0].map((file) => file.name),
    delete: async (path) => {
      await bucket.file(path).delete({ ignoreNotFound: true });
    },
  };
}

/**
 * The Storage path in a download URL, such as `listings/abc/0.jpg` in
 * `https://firebasestorage.googleapis.com/v0/b/<bucket>/o/listings%2Fabc%2F0.jpg?alt=media&token=…`
 * (the emulator's URLs have the same `/o/` part), or null for any other text, `""` included.
 */
export function storagePath(url: string): string | null {
  const encoded = /\/o\/([^?#]+)/.exec(url)?.[1];
  if (encoded === undefined) return null;
  try {
    return decodeURIComponent(encoded);
  } catch {
    return null;
  }
}

/**
 * Deletes the files of the deleted listing [listingId], under `listings/{listingId}/`, except the
 * ones [keptUrls] point to: the covers its rentals still show. It never throws, as the listing is
 * already deleted: a folder that cannot be listed, or a file that cannot be deleted, is logged and
 * left in Storage, and the other files are still deleted.
 */
export async function deleteUnusedPhotos(
  files: PhotoFiles,
  listingId: string,
  keptUrls: string[],
): Promise<void> {
  const kept = new Set(keptUrls.map(storagePath));
  let paths: string[];
  try {
    paths = await files.list(`listings/${listingId}/`);
  } catch (error) {
    logger.error(`Could not list the photos of the deleted listing ${listingId}.`, error);
    return;
  }
  const unused = paths.filter((path) => !kept.has(path));
  const results = await Promise.allSettled(unused.map((path) => files.delete(path)));
  results.forEach((result, i) => {
    if (result.status === "rejected") {
      logger.error(`Could not delete ${unused[i]} of the deleted listing.`, result.reason);
    }
  });
}
