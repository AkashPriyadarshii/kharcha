/**
 * Backup-JSON document picker for the plain Restore JSON path, mirroring
 * pickCsvText (csvFileImport.ts) and EncryptedBackupSheet's file-pick flow
 * exactly: on web the picked asset is read with `fetch(asset.uri)`, on
 * native with `new File(asset.uri).text()` from expo-file-system. The
 * native modules are lazy-required inside `pickBackupJsonText` so this
 * file can be imported by `node --test` without pulling in React Native /
 * Expo native modules.
 *
 * The picker only returns text: callers feed it into the existing
 * restoreText state so the preview/confirm guard (summarizeBackupJson +
 * explicit confirmation) stays the single restore path.
 *
 * Type set: 'application/json' + 'text/plain' (the encrypted-backup flow's
 * types) plus the any-type wildcard — on Android backup .json files are
 * often served as application/octet-stream or an unknown type and would
 * otherwise be greyed out; content validity is enforced afterwards by
 * summarizeBackupJson/restoreFromJson, not by the picker.
 */

const BACKUP_JSON_READ_ERROR =
  'Could not read that file — choose the backup JSON file again, or paste its contents instead.';

/** Raw text of a picked backup JSON plus the asset's file name ('' when unnamed). */
export interface PickedBackupJsonFile {
  text: string;
  name: string;
}

/**
 * Opens the system document picker for a backup JSON file and returns its
 * raw text plus the asset file name (`asset.name ?? ''`), or `null` when
 * the user cancels (or no asset comes back). Throws a user-safe Error when
 * the pick or the read fails; native error details are not leaked.
 *
 * copyToCacheDirectory is true (as in EncryptedBackupSheet and the CSV
 * picker): the native read below goes through `new File(asset.uri).text()`,
 * which needs the cache copy to read Android `content://` URIs reliably.
 */
export async function pickBackupJsonText(): Promise<PickedBackupJsonFile | null> {
  try {
    // Lazy requires: top-level native imports would break `node --test`
    // importing this file (see csvFileImport.ts).
    // eslint-disable-next-line @typescript-eslint/no-require-imports
    const DocumentPicker = require('expo-document-picker') as typeof import('expo-document-picker');
    // eslint-disable-next-line @typescript-eslint/no-require-imports
    const { File } = require('expo-file-system') as typeof import('expo-file-system');
    // eslint-disable-next-line @typescript-eslint/no-require-imports
    const { Platform } = require('react-native') as typeof import('react-native');

    const result = await DocumentPicker.getDocumentAsync({
      type: ['application/json', 'text/plain', '*/*'],
      copyToCacheDirectory: true,
      multiple: false,
    });
    if (result.canceled) return null;
    const asset = result.assets[0];
    if (!asset) return null;

    let text: string;
    if (Platform.OS === 'web') {
      const response = await fetch(asset.uri);
      if (!response.ok) throw new Error(BACKUP_JSON_READ_ERROR);
      text = await response.text();
    } else {
      text = await new File(asset.uri).text();
    }
    return { text, name: asset.name ?? '' };
  } catch {
    throw new Error(BACKUP_JSON_READ_ERROR);
  }
}
