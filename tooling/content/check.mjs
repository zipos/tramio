#!/usr/bin/env node
// Check authored tours: node tooling/content/check.mjs [--voice] [--timeline] [routeId ...]
// --voice also requires an up-to-date recording of every text.
import { readdirSync } from 'node:fs';
import { join } from 'node:path';
import { checkTour, loadRoute, loadTour, loadVoice, root, voiceProblems } from './tour.mjs';

const ids = process.argv.slice(2).filter((a) => !a.startsWith('-'));
const all = ids.length > 0 ? ids : readdirSync(join(root, 'content/routes'));
let failed = false;
for (const id of all) {
  const tour = loadTour(id);
  if (!tour) {
    console.log(`${id}: no tour.json`);
    failed = true;
    continue;
  }
  const { errors, warnings, timeline } = checkTour(loadRoute(id), tour, loadVoice(id));
  if (process.argv.includes('--voice')) errors.push(...voiceProblems(id, tour));
  console.log(
    `\n${id}: ${tour.pois.length} POIs, ${errors.length} errors, ${warnings.length} warnings`,
  );
  if (process.argv.includes('--timeline') || ids.length > 0) console.table(timeline);
  for (const e of errors) console.log(`  ERROR ${e}`);
  for (const w of warnings) console.log(`  warn  ${w}`);
  if (errors.length > 0) failed = true;
}
process.exit(failed ? 1 : 0);
