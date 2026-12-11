const fs = require('fs');
const path = require('path');
const { withDangerousMod } = require('expo/config-plugins');

const KEEP_RULES = `
# WorkManager + Room: generated *_Impl classes are instantiated reflectively
# (WorkManagerInitializer -> Room.getGeneratedImplementation). R8 otherwise
# strips the no-arg constructor and release builds crash at startup with
# NoSuchMethodException: androidx.work.impl.WorkDatabase_Impl.<init>.
-keep class androidx.work.impl.WorkDatabase_Impl { *; }
-keep class * extends androidx.room.RoomDatabase { *; }
`;

// Idempotent append, exported for testing.
function applyKeepRules(contents) {
  if (contents.includes('WorkDatabase_Impl')) {
    return contents;
  }
  return contents + KEEP_RULES;
}

/**
 * Appends WorkManager/Room keep rules to android/app/proguard-rules.pro
 * during prebuild, so CI-generated projects (android/ is gitignored)
 * carry them into release (minifyEnabled) builds.
 */
function withWorkManagerKeepRules(config) {
  return withDangerousMod(config, [
    'android',
    async (config) => {
      const proguardPath = path.join(
        config.modRequest.projectRoot,
        'android',
        'app',
        'proguard-rules.pro'
      );
      const existing = fs.existsSync(proguardPath)
        ? fs.readFileSync(proguardPath, 'utf8')
        : '';
      fs.writeFileSync(proguardPath, applyKeepRules(existing));
      return config;
    },
  ]);
}

module.exports = withWorkManagerKeepRules;
module.exports.applyKeepRules = applyKeepRules;
