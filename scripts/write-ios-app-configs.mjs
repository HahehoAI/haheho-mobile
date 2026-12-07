// Runs after every `npx cap copy` / `npx cap sync` (package.json → "capacitor:copy:after").
// iOS apps with their own start page (app-configs/<name>.json) get their own
// capacitor.config.json in ios/App/<NAME>/, made from the synced App one:
//   - server.url = the app's start link. iOS can't add a query (e.g. ?token=…)
//     through server.appStartPath, so the whole link becomes server.url, and
//     server.allowNavigation keeps that host inside the app.
//   - the push plugin is left out when "push": false, so the app never asks for
//     notification permission.
// The Xcode target bundles that file instead of App/capacitor.config.json.
import { existsSync, readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { join } from 'node:path';

if ((process.env.CAPACITOR_PLATFORM_NAME || 'ios') !== 'ios') process.exit(0);

const iosApp = 'ios/App';
const synced = join(iosApp, 'App', 'capacitor.config.json');
if (!existsSync(synced)) process.exit(0);
const base = JSON.parse(readFileSync(synced, 'utf8'));

for (const name of ['jhc']) {
  const app = JSON.parse(readFileSync(join('app-configs', `${name}.json`), 'utf8'));
  const config = structuredClone(base);
  const start = new URL(app.startUrl);
  config.server = { ...config.server, url: app.startUrl, allowNavigation: [start.host] };
  delete config.server.appStartPath;
  if (app.push === false) {
    config.packageClassList = (config.packageClassList || []).filter((c) => !/Firebase/i.test(c));
    if (config.plugins) delete config.plugins.FirebaseMessaging;
  }
  const dir = join(iosApp, name.toUpperCase());
  mkdirSync(dir, { recursive: true });
  writeFileSync(join(dir, 'capacitor.config.json'), JSON.stringify(config, null, '\t') + '\n');
  console.log(`[haheho] ios/App/${name.toUpperCase()}/capacitor.config.json → ${start.origin}${start.pathname}`);
}
