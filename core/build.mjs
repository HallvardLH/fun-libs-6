// Bundles the shared game rules and UI strings (core/src) into one script both apps run, so iOS and Android
// share one source of truth for the 24 languages' word rules and translations.
//
//   cd core && npm install && npm run build      (npm run check: fail if the committed outputs are stale)
//
// Writes, for iOS:
//   ios/FunLibs/Resources/FunLibsCore.js              loaded by ios/FunLibs/Core/Core.swift (JavaScriptCore)
//   ios/FunLibs/Core/Strings.generated.swift          typed accessors for every UI string, from en.ts
// and for Android:
//   android/app/src/main/assets/FunLibsCore.js        loaded by app/funlibs/core/Core.kt (QuickJS)
//   android/app/src/main/java/app/funlibs/core/StringsGenerated.kt
// and for the backend:
//   supabase/functions/send-push/strings.generated.js   the push notification texts, for the send-push edge function
// All outputs are committed, so the app builds don't need Node.
import { build } from 'esbuild';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const repo = resolve(here, '..');
const core = here;
const CHECK = process.argv.includes('--check');
const stale = [];
/** Writes an output, or in --check mode records it when the committed file differs. */
function output(path, text) {
	const full = join(repo, path);
	if (CHECK) {
		const now = existsSync(full) ? readFileSync(full, 'utf8') : null;
		if (now !== text) stale.push(path);
		return;
	}
	mkdirSync(dirname(full), { recursive: true });
	writeFileSync(full, text);
}

export const LANGUAGES = ['en', 'nb', 'es', 'de', 'pt', 'fr', 'sv', 'da', 'it', 'nl', 'hi', 'zh', 'ja', 'id', 'ko', 'vi', 'tr', 'bn', 'ru', 'pl', 'uk', 'th', 'ta', 'ms'];
const src = (p) => JSON.stringify(join(core, 'src', p).replaceAll('\\', '/'));

const entry = `
import * as lib from ${src('game/lib.ts')};
import { playerForWord } from ${src('game/party.ts')};
import * as quality from ${src('game/quality.ts')};
import * as sale from ${src('game/sale.ts')};
${LANGUAGES.map((l) => `import { ${l} } from ${src(`i18n/${l}.ts`)};`).join('\n')}

const STRINGS = { ${LANGUAGES.join(', ')} };

function lookup(lang, path) {
	let v = STRINGS[lang] ?? STRINGS.en;
	for (const k of path.split('.')) v = v == null ? undefined : v[k];
	return v === undefined && lang !== 'en' ? lookup('en', path) : v;
}

/** A UI string. Functions are called with the arguments; a missing string shows its path. */
export function t(lang, path, args) {
	const v = lookup(lang, path);
	if (typeof v === 'function') return String(v(...(args ?? [])));
	return v == null ? path : String(v);
}

/** A list of strings returned by a function, like plus.cardBullets(limit). */
export function tl(lang, path, args) {
	const v = lookup(lang, path);
	const r = typeof v === 'function' ? v(...(args ?? [])) : v;
	return Array.isArray(r) ? r.map(String) : r == null ? [] : [String(r)];
}

/** A list of objects returned by a function, like plus.benefits(limit, free): [{ title, body }]. */
export function td(lang, path, args) {
	const v = lookup(lang, path);
	const r = typeof v === 'function' ? v(...(args ?? [])) : v;
	return Array.isArray(r) ? JSON.parse(JSON.stringify(r)) : [];
}

/** A list or a group of strings, as plain data (functions left out). */
export function value(lang, path) {
	const v = lookup(lang, path);
	return v == null ? null : JSON.parse(JSON.stringify(v));
}

/** The keys of a group of strings, e.g. the packs or the tags. */
export function keys(lang, path) {
	const v = lookup(lang, path);
	return v && typeof v === 'object' ? Object.keys(v) : [];
}

export const game = { ...lib, ...quality, ...sale, playerForWord };

const API = { t, tl, td, value, keys, game };

/** For Android: calls a function by path ("t", "game.storySegments") with JSON arguments and returns JSON. */
export function json(path, argsJson) {
	let target = API;
	const parts = path.split('.');
	for (const p of parts.slice(0, -1)) target = target[p];
	const r = target[parts[parts.length - 1]](...JSON.parse(argsJson));
	return JSON.stringify(r === undefined ? null : r);
}
`;

const result = await build({
	stdin: { contents: entry, resolveDir: core, loader: 'ts', sourcefile: 'core-entry.ts' },
	bundle: true,
	write: false,
	format: 'iife',
	globalName: 'FunLibsCore',
	platform: 'neutral',
	mainFields: ['module', 'main'],
	target: 'es2022',
	minify: true,
	legalComments: 'none',
	// JavaScriptCore has no `self`/`window`; some packages in the game code look for them.
	banner: { js: 'var self = globalThis;' },
	logLevel: 'warning',
});
const bundle = result.outputFiles[0].text;
output('ios/FunLibs/Resources/FunLibsCore.js', bundle);
output('android/app/src/main/assets/FunLibsCore.js', bundle);
console.log(`FunLibsCore.js: ${(bundle.length / 1024).toFixed(0)} KB`);

// Typed Swift accessors, from the shape of the English strings (functions included, for their arity).
const SWIFT_KEYWORDS = new Set(['associatedtype', 'class', 'deinit', 'enum', 'extension', 'fileprivate', 'func', 'import', 'init', 'inout', 'internal', 'let', 'open', 'operator', 'private', 'protocol', 'public', 'rethrows', 'static', 'struct', 'subscript', 'typealias', 'var', 'break', 'case', 'continue', 'default', 'defer', 'do', 'else', 'fallthrough', 'for', 'guard', 'if', 'in', 'repeat', 'return', 'switch', 'where', 'while', 'as', 'catch', 'false', 'is', 'nil', 'super', 'self', 'Self', 'throw', 'throws', 'true', 'try', 'Type', 'Any', 'some']);
const ident = (k) => (/^[A-Za-z_][A-Za-z0-9_]*$/.test(k) ? (SWIFT_KEYWORDS.has(k) ? `\`${k}\`` : k) : null);
// Suffixed, so a group called `string` or `color` cannot shadow a Swift type.
const typeName = (k) => k[0].toUpperCase() + k.slice(1) + "Group";

const enModule = await build({
	entryPoints: [join(core, 'src/i18n/en.ts')],
	bundle: true,
	write: false,
	format: 'esm',
	platform: 'neutral',
	logLevel: 'warning',
});
const { en: enObject } = await import(`data:text/javascript,${encodeURIComponent(enModule.outputFiles[0].text)}`);

let swift = `// Generated by core/build.mjs from core/src/i18n/en.ts. Don't edit by hand: change the strings there and run npm run build.
// Every string resolves in the app language through FunLibsCore.js, falling back to English.
import Foundation

`;
function emit(obj, path, indent) {
	let out = '';
	const pad = '\t'.repeat(indent);
	for (const [key, v] of Object.entries(obj)) {
		const name = ident(key);
		if (!name) continue;
		const p = path ? `${path}.${key}` : key;
		if (typeof v === 'string') {
			out += `${pad}var ${name}: String { core.t("${p}") }\n`;
		} else if (typeof v === 'function') {
			const n = v.length;
			const params = Array.from({ length: n }, (_, i) => `_ a${i}: Any`).join(', ');
			const args = Array.from({ length: n }, (_, i) => `a${i}`).join(', ');
			// Called with sample numbers, to tell functions that return a list (plus.cardBullets) from those returning text.
			let sample;
			try {
				sample = v(...Array.from({ length: n }, () => 2));
			} catch {}
			if (Array.isArray(sample) && sample.length && typeof sample[0] === 'object') {
				// plus.benefits: [{ title, body }]
				out += `${pad}func ${name}(${params}) -> [[String: String]] { core.tdicts("${p}", [${args}]) }\n`;
			} else if (Array.isArray(sample)) {
				out += `${pad}func ${name}(${params}) -> [String] { core.tlist("${p}", [${args}]) }\n`;
			} else {
				out += `${pad}func ${name}(${params}) -> String { core.t("${p}", [${args}]) }\n`;
			}
		} else if (Array.isArray(v)) {
			out += `${pad}var ${name}: [String] { core.list("${p}") }\n`;
		} else if (v && typeof v === 'object') {
			const T = typeName(key);
			out += `${pad}var ${name}: ${T} { ${T}(core: core) }\n`;
			out += `${pad}struct ${T} {\n${pad}\tlet core: Strings\n${emit(v, p, indent + 1)}${pad}}\n`;
		}
	}
	return out;
}
swift += `extension Strings {\n${emit(enObject, '', 1)}}\n`;
output('ios/FunLibs/Core/Strings.generated.swift', swift);
console.log(`Strings.generated.swift: ${swift.split('\n').length} lines`);

// The same accessors in Kotlin: `str.common.back`, `str.game.wordOf(1, 5)`.
const KOTLIN_KEYWORDS = new Set(['as', 'break', 'class', 'continue', 'do', 'else', 'false', 'for', 'fun', 'if', 'in', 'interface', 'is', 'null', 'object', 'package', 'return', 'super', 'this', 'throw', 'true', 'try', 'typealias', 'typeof', 'val', 'var', 'when', 'while']);
const kident = (k) => (/^[A-Za-z_][A-Za-z0-9_]*$/.test(k) ? (KOTLIN_KEYWORDS.has(k) ? `\`${k}\`` : k) : null);
function emitKotlin(obj, path, indent) {
	let out = '';
	const pad = '    '.repeat(indent);
	for (const [key, v] of Object.entries(obj)) {
		const name = kident(key);
		if (!name) continue;
		const p = path ? `${path}.${key}` : key;
		if (typeof v === 'string') {
			out += `${pad}val ${name}: String get() = s.t("${p}")\n`;
		} else if (typeof v === 'function') {
			const n = v.length;
			const params = Array.from({ length: n }, (_, i) => `a${i}: Any?`).join(', ');
			const args = Array.from({ length: n }, (_, i) => `a${i}`).join(', ');
			let sample;
			try {
				sample = v(...Array.from({ length: n }, () => 2));
			} catch {}
			if (Array.isArray(sample) && sample.length && typeof sample[0] === 'object') {
				out += `${pad}fun ${name}(${params}): List<Map<String, String>> = s.tdicts("${p}", listOf(${args}))\n`;
			} else if (Array.isArray(sample)) {
				out += `${pad}fun ${name}(${params}): List<String> = s.tlist("${p}", listOf(${args}))\n`;
			} else {
				out += `${pad}fun ${name}(${params}): String = s.t("${p}", listOf(${args}))\n`;
			}
		} else if (Array.isArray(v)) {
			out += `${pad}val ${name}: List<String> get() = s.list("${p}")\n`;
		} else if (v && typeof v === 'object') {
			const T = typeName(key);
			out += `${pad}val ${name}: ${T} get() = ${T}(s)\n`;
			out += `${pad}class ${T}(private val s: Strings) {\n${emitKotlin(v, p, indent + 1)}${pad}}\n`;
		}
	}
	return out;
}
let kotlin = `// Generated by core/build.mjs from core/src/i18n/en.ts. Don't edit by hand: change the strings there and run npm run build.
// Every string resolves in the app language through FunLibsCore.js, falling back to English.
@file:Suppress("unused", "PropertyName", "FunctionName", "ClassName")

package app.funlibs.core

`;
for (const [key, v] of Object.entries(enObject)) {
	const name = kident(key);
	if (!name || !v || typeof v !== 'object' || Array.isArray(v)) continue;
	const T = typeName(key);
	kotlin += `val Strings.${name}: ${T} get() = ${T}(this)\n`;
	kotlin += `class ${T}(private val s: Strings) {\n${emitKotlin(v, key, 1)}}\n\n`;
}
output('android/app/src/main/java/app/funlibs/core/StringsGenerated.kt', kotlin);
console.log(`StringsGenerated.kt: ${kotlin.split('\n').length} lines`);

// The strings the send-push edge function writes notifications with, in every language (an ES module for Deno).
const pushModule = await build({
	stdin: {
		contents: `${LANGUAGES.map((l) => `import { ${l} } from ${src(`i18n/${l}.ts`)};`).join('\n')}
const pick = (s) => ({ push: s.push, reasons: s.report.reasons, packs: s.packs.list, untitled: s.common.untitledStory });
export const PUSH_STRINGS = { ${LANGUAGES.map((l) => `${l}: pick(${l})`).join(', ')} };
`,
		resolveDir: core,
		loader: 'ts',
		sourcefile: 'push-entry.ts',
	},
	bundle: true,
	write: false,
	format: 'esm',
	platform: 'neutral',
	target: 'es2022',
	minify: true,
	legalComments: 'none',
	logLevel: 'warning',
});
output(
	'supabase/functions/send-push/strings.generated.js',
	`// Generated by core/build.mjs from core/src/i18n. Don't edit by hand: change the strings there and run npm run build.\n${pushModule.outputFiles[0].text}`,
);

if (CHECK) {
	if (stale.length) {
		console.error(`Out of date (run npm run build in core/ and commit):\n  ${stale.join('\n  ')}`);
		process.exit(1);
	}
	console.log('All generated files are up to date.');
}
