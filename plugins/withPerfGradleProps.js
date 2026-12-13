const fs = require('fs');
const path = require('path');
const { withDangerousMod } = require('expo/config-plugins');

// Release size props, applied to the generated android/gradle.properties
// during prebuild (android/ is gitignored; never hand-edit it):
// - shrinkResources: strip resources R8 proves unused (minify already on).
// - GIF/WebP natives off: zero .gif/.webp references in app/src, but the
//   template enables libgifimage/libwebp (~1.4MB raw) by default.
const PERF_PROPS = [
  ['android.enableShrinkResourcesInReleaseBuilds', 'true'],
  ['expo.gif.enabled', 'false'],
  ['expo.webp.enabled', 'false'],
];

// Replace-or-append each key, idempotent. Exported for testing.
function applyPerfGradleProps(contents) {
  let out = contents;
  for (const [key, value] of PERF_PROPS) {
    const line = `${key}=${value}`;
    const re = new RegExp(`^${key.replace(/\./g, '\\.')}.*$`, 'm');
    if (re.test(out)) {
      out = out.replace(re, line);
    } else {
      if (out !== '' && !out.endsWith('\n')) out += '\n';
      out += `${line}\n`;
    }
  }
  return out;
}

/**
 * Sets release size props in android/gradle.properties during prebuild,
 * so CI-generated projects carry them into release builds.
 */
function withPerfGradleProps(config) {
  return withDangerousMod(config, [
    'android',
    async (config) => {
      const propsPath = path.join(
        config.modRequest.projectRoot,
        'android',
        'gradle.properties'
      );
      const existing = fs.existsSync(propsPath)
        ? fs.readFileSync(propsPath, 'utf8')
        : '';
      fs.writeFileSync(propsPath, applyPerfGradleProps(existing));
      return config;
    },
  ]);
}

module.exports = withPerfGradleProps;
module.exports.applyPerfGradleProps = applyPerfGradleProps;
