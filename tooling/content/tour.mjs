// Shared loading and checking of content/routes/<id>/{route,tour}.json.

import { createHash } from 'node:crypto';
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { cumulative, haversine, pointAt, project, sideOf } from './geo.mjs';

export const root = join(dirname(fileURLToPath(import.meta.url)), '..', '..');
export const LANGUAGES = ['pl', 'en'];

/** Trigger circle radius. The rider crosses it in 10-20 s, enough for the 3 s dwell. */
export const TRIGGER_RADIUS_M = 80;
export const DWELL_SEC = 3;
/** Narration starts roughly this far before the trigger centre (entry + dwell + GPS interval). */
const FIRES_BEFORE_CENTRE_M = 30;
/** Speaking rate assumed until a text is recorded, measured on the first 88 recordings. */
const CHARS_PER_SEC = { pl: 12.2, en: 15 };
/** Memorial texts are spoken more slowly. */
const MEMORIAL_RATE = 0.93;
const MAX_SEGMENT_SEC = 40;

/** `{1944|nineteen forty-four}` shows the first half and speaks the second. */
const MARKUP = /\{([^{}|]+)\|([^{}|]+)\}/gu;
export const captionOf = (text) => text.replace(MARKUP, '$1');
export const spokenOf = (text) => text.replace(MARKUP, '$2');

export function loadRoute(id) {
  const route = JSON.parse(readFileSync(join(root, 'content/routes', id, 'route.json'), 'utf8'));
  return { ...route, cum: cumulative(route.polyline) };
}

export function loadTour(id) {
  const path = join(root, 'content/routes', id, 'tour.json');
  return existsSync(path) ? JSON.parse(readFileSync(path, 'utf8')) : null;
}

/** Recordings made by tooling/voice/render.py: `{ "<poi>:<lang>": { seconds, text, voice, label } }`. */
export function loadVoice(id) {
  const path = join(root, 'content/routes', id, 'voice.json');
  return existsSync(path) ? JSON.parse(readFileSync(path, 'utf8')) : {};
}

const textHash = (text) => createHash('sha256').update(text).digest('hex').slice(0, 16);

/** Recordings that are missing, or were made from an older text. */
export function voiceProblems(id, tour, voice = loadVoice(id)) {
  const problems = [];
  for (const poi of tour.pois) {
    for (const lang of LANGUAGES) {
      const key = `${poi.id}:${lang}`;
      const file = join(root, 'content/routes', id, 'audio', lang, `${poi.id}.m4a`);
      if (!voice[key] || !existsSync(file)) problems.push(`${key} is not recorded`);
      else if (voice[key].text !== textHash(spokenOf(poi.narratives[lang])))
        problems.push(`${key} was recorded from an older text`);
    }
  }
  return problems;
}

/** Scheduled seconds since the first stop at a distance along the route. */
export function scheduledAt(route, along) {
  const s = route.stops;
  for (let i = 1; i < s.length; i++) {
    if (along <= s[i].alongRouteM || i === s.length - 1) {
      const span = s[i].alongRouteM - s[i - 1].alongRouteM || 1;
      const t = Math.max(0, Math.min(1, (along - s[i - 1].alongRouteM) / span));
      return (
        s[i - 1].scheduledOffsetSec + t * (s[i].scheduledOffsetSec - s[i - 1].scheduledOffsetSec)
      );
    }
  }
  return 0;
}

export function segmentSeconds(tour, poi, lang, voice) {
  const measured = voice[`${poi.id}:${lang}`]?.seconds;
  if (measured) return measured;
  const rate = CHARS_PER_SEC[lang] * (poi.tone === 'memorial' ? MEMORIAL_RATE : 1);
  return spokenOf(poi.narratives[lang]).length / rate;
}

const SIDE_WORDS = {
  pl: {
    left: /\b(?:po|z|na|w) lew(?:ej|o|ą)\b|\blew(?:ej|a|ą) stron/giu,
    right: /\b(?:po|z|na|w) praw(?:ej|o|ą)\b|\bpraw(?:ej|a|ą) stron/giu,
  },
  en: {
    left: /\b(?:on|to|at) (?:your|the|our) left\b|\bleft-hand side\b/giu,
    right: /\b(?:on|to|at) (?:your|the|our) right\b|\bright-hand side\b/giu,
  },
};
const COMPASS = {
  en: /\b(?:to|on) the (?:north|south|east|west)(?:ern side)?\b|\b(?:north|south|east|west)(?:bound|wards?)\b/giu,
};

/** @returns {{ errors: string[], warnings: string[], timeline: object[] }} */
export function checkTour(route, tour, voice = {}) {
  const errors = [];
  const warnings = [];
  const timeline = [];
  const err = (poi, m) => errors.push(`${poi?.id ?? tour.id}: ${m}`);
  const warn = (poi, m) => warnings.push(`${poi?.id ?? tour.id}: ${m}`);

  if (tour.id !== route.id) err(null, `tour id ${tour.id} does not match route ${route.id}`);
  for (const f of ['title', 'subtitle', 'description', ...(tour.notice ? ['notice'] : [])]) {
    for (const lang of LANGUAGES) if (!tour[f]?.[lang]) err(null, `missing ${f}.${lang}`);
  }

  const ids = new Set();
  let prev = null;
  for (const poi of tour.pois) {
    if (!/^poi-[a-z0-9-]+$/u.test(poi.id ?? '')) err(poi, 'id must look like poi-some-name');
    if (ids.has(poi.id)) err(poi, 'duplicate id');
    ids.add(poi.id);
    if (!['landmark', 'architectural-detail', 'trivia'].includes(poi.category))
      err(poi, 'bad category');
    if (!['standard', 'memorial'].includes(poi.tone)) err(poi, 'tone must be standard or memorial');
    if (!Number.isInteger(poi.priority)) err(poi, 'priority must be an integer');
    if (
      typeof poi.triggerAlongM !== 'number' ||
      poi.triggerAlongM < 0 ||
      poi.triggerAlongM > route.lengthM
    ) {
      err(poi, `triggerAlongM must be within 0..${route.lengthM}`);
      continue;
    }

    for (const lang of LANGUAGES) {
      if (!poi.label?.[lang]) err(poi, `missing label.${lang}`);
      const raw = poi.narratives?.[lang];
      if (!raw) {
        err(poi, `missing narratives.${lang}`);
        continue;
      }
      const spoken = spokenOf(raw);
      if (/[{}|]/u.test(spoken)) err(poi, `${lang}: broken {caption|spoken} markup`);
      if (/\d/u.test(spoken)) err(poi, `${lang}: digits in spoken text; use {1944|spoken words}`);
      if (/[<>*_#[\]]/u.test(spoken)) err(poi, `${lang}: markup characters in spoken text`);
      if (COMPASS[lang]?.test(spoken))
        warn(poi, `${lang}: compass direction; riders need left/right`);
      const sec = segmentSeconds(tour, poi, lang, voice);
      if (sec > MAX_SEGMENT_SEC)
        err(poi, `${lang}: ${sec.toFixed(0)} s spoken, max ${MAX_SEGMENT_SEC}`);
      if (sec < 6) warn(poi, `${lang}: only ${sec.toFixed(0)} s`);

      for (const side of ['left', 'right']) {
        const mentions = (spoken.match(SIDE_WORDS[lang][side]) ?? []).length;
        const cues = (poi.cues ?? []).filter((c) => c.side === side).length;
        if (mentions > 0 && cues === 0) err(poi, `${lang}: says "${side}" but has no ${side} cue`);
        if (mentions > cues && cues > 0)
          warn(poi, `${lang}: ${mentions}x "${side}" but ${cues} cue(s)`);
      }
    }

    for (const cue of poi.cues ?? []) {
      const p = [cue.lat, cue.lon];
      const hit = project(route.polyline, route.cum, p, {
        minAlong: Math.max(0, poi.triggerAlongM - 150),
        maxAlong: poi.triggerAlongM + 900,
      });
      const got = sideOf(route.polyline, route.cum, p, hit.alongM);
      if (got.offsetM >= 8 && got.side !== cue.side) {
        err(poi, `cue "${cue.what}" is on the ${got.side}, not the ${cue.side}`);
      }
      if (got.offsetM < 8)
        warn(poi, `cue "${cue.what}" is ${got.offsetM.toFixed(0)} m off the line; side unclear`);
      if (hit.distM > 400)
        warn(poi, `cue "${cue.what}" is ${hit.distM.toFixed(0)} m away; can the rider see it?`);
      if (hit.alongM < poi.triggerAlongM - 60 && hit.distM < 60) {
        err(
          poi,
          `cue "${cue.what}" is ${(poi.triggerAlongM - hit.alongM).toFixed(0)} m behind the trigger`,
        );
      }
    }

    if (!Array.isArray(poi.claims) || poi.claims.length === 0) err(poi, 'no claims listed');
    for (const c of poi.claims ?? []) {
      if (!c.id || !c.text) err(poi, 'claim needs id and text');
      if (c.verdict !== 'confirmed') err(poi, `claim ${c.id} is ${c.verdict}`);
      if (!/^https?:\/\//u.test(c.sourceUrl ?? '')) err(poi, `claim ${c.id} has no sourceUrl`);
      if (!c.checkedAt) err(poi, `claim ${c.id} has no checkedAt`);
    }

    const start = scheduledAt(route, Math.max(0, poi.triggerAlongM - FIRES_BEFORE_CENTRE_M));
    const secs = Math.max(
      ...LANGUAGES.map((l) => (poi.narratives?.[l] ? segmentSeconds(tour, poi, l, voice) : 0)),
    );
    if (prev) {
      if (poi.triggerAlongM <= prev.poi.triggerAlongM) err(poi, 'POIs must be in route order');
      const gapM = haversine(
        pointAt(route.polyline, route.cum, prev.poi.triggerAlongM),
        pointAt(route.polyline, route.cum, poi.triggerAlongM),
      );
      if (gapM < 2 * TRIGGER_RADIUS_M)
        err(poi, `trigger circle overlaps ${prev.poi.id} (${gapM.toFixed(0)} m apart)`);
      const late = prev.end - start;
      // The engine queues a trigger that lands during speech, so a short overrun
      // only delays the next segment. A long one means it plays after the view.
      if (late > 12) err(poi, `starts ${late.toFixed(0)} s before ${prev.poi.id} finishes`);
      else if (late > 0) warn(poi, `queues ${late.toFixed(0)} s behind ${prev.poi.id}`);
    }
    const row = { poi, start, end: Math.max(start, prev?.end ?? 0) + secs };
    timeline.push({
      id: poi.id,
      alongM: poi.triggerAlongM,
      startsAt: Math.round(start),
      speaksSec: Math.round(secs),
      silenceBefore: Math.round(prev ? start - prev.end : start),
    });
    prev = row;
  }
  return { errors, warnings, timeline };
}
