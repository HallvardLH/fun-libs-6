// Core Fun Libs game logic, ported from v4 with the same behaviour.
// Pure functions only: no React, no network.
// The word-level rules (hints, wand words, a/an) are English here; the other languages have their own folder (./nb, ./es, ./hi…).
import nlp from 'compromise';
import { articleFor } from './articles';
import * as bn from './bn';
import * as da from './da';
import * as de from './de';
import { PROMPT_EXPLANATIONS, PROMPT_FILLS } from './dictionaries';
import * as es from './es';
import * as fr from './fr';
import * as hi from './hi';
import * as id from './id';
import * as it from './it';
import * as ja from './ja';
import * as ko from './ko';
import { levenshtein } from './levenshtein';
import * as ms from './ms';
import * as nb from './nb';
import * as nl from './nl';
import * as pl from './pl';
import { MORE_EXPLANATIONS, MORE_FILLS } from './promptWords';
import * as pt from './pt';
import * as ru from './ru';
import * as sv from './sv';
import * as ta from './ta';
import * as th from './th';
import * as tr from './tr';
import * as uk from './uk';
import * as vi from './vi';
import * as zh from './zh';

/** Languages a story can be written in. Each has its own word rules. Matches the app's languages. */
export type GameLanguage = 'en' | 'nb' | 'es' | 'de' | 'pt' | 'fr' | 'sv' | 'da' | 'it' | 'nl' | 'hi' | 'zh' | 'ja' | 'id' | 'ko' | 'vi' | 'tr' | 'bn' | 'ru' | 'pl' | 'uk' | 'th' | 'ta' | 'ms';

/** The word rules of the languages other than English: hints, wand words, and agreement in the finished story. */
const RULES = { nb, es, de, pt, fr, sv, da, it, nl, hi, zh, ja, id, ko, vi, tr, bn, ru, pl, uk, th, ta, ms } satisfies Record<Exclude<GameLanguage, 'en'>, {
	describe: (prompt: string) => string;
	fill: (prompt: string) => string;
	agree: (segments: StorySegment[], prompts: string[], answered: boolean[]) => void;
}>;
const rulesFor = (language?: GameLanguage) => (language && language !== 'en' ? RULES[language] : null);

/** One prompt and the indices in `parsed_text` where its answer is inserted. */
export type PromptEntry = Record<string, number[]>;

export interface ParsedLib {
	/** Alternates text, blank, text, blank… Odd indices are blank placeholders. */
	parsed_text: string[];
	/** One entry per word the player fills in, in play order. */
	parsed_prompts: PromptEntry[];
	/** The language the story is written in. Left out for English. */
	language_code?: GameLanguage;
}

/** Turns "In an (Adjective) forest…" into the stored lib shape. */
export function parseTextToLib(text: string): ParsedLib {
	const parsed_text: string[] = [];
	const parsed_prompts: PromptEntry[] = [];
	const regex = /\(([^)]+)\)/g;
	let lastIndex = 0;
	let match: RegExpExecArray | null;

	while ((match = regex.exec(text)) !== null) {
		const suggestion = match[1];
		parsed_text.push(text.slice(lastIndex, match.index));
		lastIndex = regex.lastIndex;
		let promptFound = false;

		// Prompts ending in a number, like (Name 1), reuse the same answer every time they appear.
		if (/\d$/.test(suggestion)) {
			for (const prompt of parsed_prompts) {
				if (Object.keys(prompt)[0] === suggestion) {
					prompt[suggestion].push(parsed_text.length);
					promptFound = true;
					break;
				}
			}
		}

		if (!promptFound) parsed_prompts.push({ [suggestion]: [parsed_text.length] });
		parsed_text.push('');
	}

	parsed_text.push(text.slice(lastIndex));
	return { parsed_text, parsed_prompts };
}

/** Rebuilds the editable "(Prompt)" text from a stored lib, for editing. */
export function reconstructLibText({ parsed_text, parsed_prompts }: ParsedLib): string {
	const textCopy = [...parsed_text];
	for (const promptObj of parsed_prompts) {
		const prompt = Object.keys(promptObj)[0];
		for (const index of promptObj[prompt]) {
			if (textCopy[index] === '') textCopy[index] = `(${prompt})`;
			else textCopy.splice(index, 0, `(${prompt})`);
		}
	}
	return textCopy.join('');
}

/** The prompt label at a play position, e.g. "Name 1". */
export function getPrompt(lib: ParsedLib, pointer: number): string {
	try {
		return Object.keys(lib.parsed_prompts[pointer])[0];
	} catch {
		return '';
	}
}

/** The prompt label without the trailing number used for repeats: "Name 1" → "Name". */
export function displayPrompt(prompt: string): string {
	return prompt.replace(/\s*\d+$/, '');
}

/** Number of words a player fills in. */
export function wordCount(lib: ParsedLib): number {
	return lib.parsed_prompts.length;
}

export type StorySegment = { kind: 'text'; text: string } | { kind: 'word'; text: string; promptIndex: number };

/**
 * Splits a lib into text and filled-word segments, for rendering with highlights.
 * Unfilled blanks fall back to the prompt label.
 */
export function storySegments(lib: ParsedLib, userInput?: string[]): StorySegment[] {
	const segments: StorySegment[] = lib.parsed_text.map((text, index) => {
		if (index % 2 === 0) return { kind: 'text', text };
		for (let i = 0; i < lib.parsed_prompts.length; i++) {
			const key = Object.keys(lib.parsed_prompts[i])[0];
			if (lib.parsed_prompts[i][key].includes(index)) {
				return { kind: 'word', text: userInput?.[i] || displayPrompt(key), promptIndex: i };
			}
		}
		return { kind: 'word', text, promptIndex: -1 };
	});
	const rules = rulesFor(lib.language_code);
	if (rules) {
		const prompts = lib.parsed_prompts.map((p) => Object.keys(p)[0]);
		rules.agree(segments, prompts, prompts.map((_, i) => !!userInput?.[i]));
		return segments;
	}
	// "a (Adjective)" becomes "an awful": the article before a blank follows the word that fills it.
	for (let i = 1; i < segments.length; i++) {
		const prev = segments[i - 1];
		if (segments[i].kind !== 'word' || prev.kind !== 'text') continue;
		prev.text = prev.text.replace(/(^|[^\p{L}])(an?)(\s+)$/iu, (_, before: string, article: string, space: string) => {
			const fixed = articleFor(segments[i].text);
			return before + (article[0] === 'A' ? fixed[0].toUpperCase() + fixed.slice(1) : fixed) + space;
		});
	}
	// "(Number) dogs" filled with 1 becomes "1 dog".
	const answered = (s: StorySegment) => s.kind === 'word' && s.promptIndex >= 0 && !!userInput?.[s.promptIndex];
	for (let i = 0; i < segments.length; i++) {
		if (answered(segments[i]) && SINGLE_COUNT.test(segments[i].text.trim())) singularizeAfter(segments, i + 1, answered);
	}
	return segments;
}

/** Answers that count exactly one thing. */
const SINGLE_COUNT = /^(?:1|one|a single|single|just one|only one)$/i;

/**
 * Makes the plural noun after a count of one singular: "1 dogs" → "1 dog", "one big hairy dogs" → "one big hairy dog".
 * Reads the words that follow, across text and filled blanks, up to the first punctuation, skipping adjectives.
 */
function singularizeAfter(segments: StorySegment[], start: number, answered: (s: StorySegment) => boolean): void {
	const words: { segment: number; index: number; word: string }[] = [];
	scan: for (let s = start; s < segments.length && words.length < 4; s++) {
		const seg = segments[s];
		if (seg.kind === 'word' && !answered(seg)) break;
		const re = /(\s*)([^\s]*)/gy;
		let m: RegExpExecArray | null;
		while ((m = re.exec(seg.text)) && m[0] !== '') {
			if (!m[2]) continue;
			if (!/^[\p{L}][\p{L}'’-]*$/u.test(m[2])) {
				// A word followed by punctuation ("dogs.") is the last one read.
				const head = m[2].match(/^[\p{L}][\p{L}'’-]*/u);
				if (head) words.push({ segment: s, index: m.index + m[1].length, word: head[0] });
				break scan;
			}
			words.push({ segment: s, index: m.index + m[1].length, word: m[2] });
			if (words.length >= 4) break scan;
		}
	}
	if (!words.length) return;
	// Tag with a plural count in front, so "buses" reads as a noun, not a verb.
	const terms = nlp(`two ${words.map((w) => w.word).join(' ')}`).terms().json() as { terms: { normal: string; tags: string[] }[] }[];
	const tags = terms.slice(1).map((t) => t.terms[0]);
	if (tags.length !== words.length) return;
	for (let k = 0; k < words.length; k++) {
		const t = tags[k].tags;
		if (t.includes('Noun') && t.includes('Plural')) {
			const single = (nlp(`two ${tags[k].normal}`).nouns().toSingular().text('normal') as string).replace(/^two /, '');
			if (!single || single.includes(' ') || single === tags[k].normal) return;
			const { segment, index, word } = words[k];
			const fixed = word[0] === word[0].toUpperCase() ? single[0].toUpperCase() + single.slice(1) : single;
			const seg = segments[segment];
			seg.text = seg.text.slice(0, index) + fixed + seg.text.slice(index + word.length);
			return;
		}
		// Only adjectives are skipped ("1 big dogs"; compromise tags colours like "Purple" as proper nouns). A singular noun stops it: in "1 dog chases cats" the word after it may be a verb.
		if (!t.includes('Adjective') && !(t.includes('ProperNoun') && !t.includes('Singular'))) return;
	}
}

/** The finished story as plain text. */
export function storyText(lib: ParsedLib, userInput?: string[]): string {
	return storySegments(lib, userInput).map((s) => s.text).join('');
}

/**
 * The opening of a lib with blanks marked, for card previews: ["One ", null, " afternoon"…]. Line breaks become
 * spaces, so a story that opens with a short line or a blank line still fills the preview's lines with text.
 */
export function previewSegments(lib: ParsedLib, maxSegments = 9): (string | null)[] {
	// Some languages keep hidden markers in the story text (Russian case markers); previews show it without them.
	const clean = (rulesFor(lib.language_code) as { clean?: (text: string) => string } | null)?.clean ?? ((t: string) => t);
	const flat = (t: string) => t.replace(/[ \t]*(\r?\n[ \t]*)+/g, ' ');
	return lib.parsed_text
		.slice(0, maxSegments)
		.map((t, i) => (i % 2 === 1 ? null : flat(clean(t))))
		.map((t, i) => (i === 0 && t !== null ? t.trimStart() : t));
}

function closestKey(baseForm: string, keys: string[]): string {
	let best = '';
	let min = Infinity;
	for (const key of keys) {
		const lower = key.toLowerCase();
		if (lower.includes(baseForm)) {
			const d = levenshtein(baseForm, lower);
			if (d < min) {
				min = d;
				best = key;
			}
		}
	}
	return best;
}

function rootForm(prompt: string): string {
	const cleaned = prompt.replace(/[0-9]/g, '').toLowerCase().trim();
	return (nlp(cleaned).out('root' as never) as unknown as string).toLowerCase();
}

// v4's hints and wand words, with this project's additions on top. Keys are lowercase.
const EXPLANATIONS: Record<string, string> = { ...lowerKeys(PROMPT_EXPLANATIONS), ...MORE_EXPLANATIONS };
const FILLS: Record<string, string[]> = { ...lowerKeys(PROMPT_FILLS), ...MORE_FILLS };

function lowerKeys<T>(o: Record<string, T>): Record<string, T> {
	return Object.fromEntries(Object.entries(o).map(([k, v]) => [k.toLowerCase(), v]));
}

/** Common ways of writing a prompt, mapped to one key: "Past tense verb" → "verb -ed". */
const ALIASES: [RegExp, string][] = [
	[/^(verb|action).*\b-?ing\b|^-?ing verb$/, 'verb -ing'],
	[/^(verb|action).*\b(-?ed|past( tense)?)\b|^past[- ]?tense (verb|action)$/, 'verb -ed'],
	[/^verb ?-?ers$/, 'verb -ers'],
	[/^verb ?-?er$/, 'verb -er'],
	[/^verb.*\b(-?s|present( tense)?)\b|^present( tense)? verb$/, 'verb -s'],
	[/\bfull name\b/, 'full name'],
	[/\b(man|men|male|boy|guy|dude)('?s)?\b.*\bname\b/, 'male name'],
	[/\b(woman|women|female|girl|lady)('?s)?\b.*\bname\b/, 'female name'],
	[/^(adjective|adverb).*\bly\b/, 'adverb -ly'],
	[/^adjective.*\best\b/, 'superlative'],
	[/rhym/, 'rhyming words'],
	[/^(part of (the )?body|bodypart)$/, 'body part'],
	[/^(parts of (the )?body|bodyparts)$/, 'body part plural'],
	[/letter of the alphabet/, 'letter'],
	[/^colou?r$/, 'color'],
	[/^(time measurement|measurements? of time|unit of time|length of time|period of time|amount of time)$/, 'amount of time'],
	[/^rooms? (in|of) (a |the )?house$/, 'room'],
	[/^(piece of clothing|clothing item|clothes)$/, 'clothing'],
	[/^(clothing items|clothing plural|pieces of clothing)$/, 'article of clothing plural'],
	[/^(disease|illness)( or (disease|illness))?$/, 'disease'],
	[/^(bad|naughty|rude) words?$/, 'silly word'],
	[/^(explicative|expletive|curse( word)?|swear( word)?)$/, 'exclamation'],
	[/^(pluralnoun|noun s|nouns plural)$/, 'plural noun'],
	[/^(word phrase|random phrase|short phrase|saying|catchphrase)$/, 'phrase'],
	[/^letter word$/, 'word'],
	[/^(film|famous film|famous movie|movie title|film title)$/, 'movie'],
	[/^(song title|famous song|song name)$/, 'song'],
	[/^(tv show|television show|show)$/, 'tv show'],
	[/^(transportation|transport|mode of transport|means of transportation)$/, 'mode of transportation'],
	[/^(celebrity|famous person|famous celebrity)( name)?$/, 'celebrity'],
	[/^(company|brand)( name)?$/, 'brand name'],
	[/^(team|sports team)( name)?$/, 'sports team'],
	[/^(candy|sweets?)$/, 'candy'],
	[/^(beverage|drink)s?$/, 'drink'],
	[/^(sound|noise|sound effect)s?$/, 'sound effect'],
	[/^(planet|planet name)$/, 'planet'],
	[/^(utensil|kitchen tool)$/, 'kitchen utensil'],
	[/^(device|gadget|electronic|electronics)$/, 'electronic device'],
	[/^(feeling|feelings|mood)$/, 'feeling'],
	[/^(place|places|location|locations)$/, 'place'],
	[/^(shoes|footwear|type of shoes)$/, 'shoe'],
	[/^(adjective|adj)\b.*\ber\b/, 'comparative'],
	[/^(he|she|his|her|him|they)\b.*\b(she|he|her|his|they)\b|^gender\b/, 'he or she'],
	[/^(singer|pop star|actor|actress|youtuber|influencer|athlete)$/, 'celebrity'],
	[/^(organ|internal organ)$/, 'body part'],
	[/^(onomatopoeia|sounding)$/, 'sound effect'],
	[/^(interjection|what you say)$/, 'exclamation'],
	[/^(dessert|desserts)$/, 'sweet'],
	[/^(sickness|illness)$/, 'disease'],
	[/^(sauce|dip)$/, 'condiment'],
	[/^dance move/, 'dance'],
	[/^(breed of dog|dog type)$/, 'dog breed'],
	[/^noun ending (with |in )?s$/, 'plural noun'],
	[/^(type of makeup|makeup)$/, 'makeup product'],
	[/^character trait$/, 'personality trait'],
	[/^time frame$/, 'amount of time'],
	[/^(type of music|music)$/, 'music genre'],
	[/^surname$/, 'last name'],
	[/^(river|lake|ocean|sea)$/, 'body of water'],
	[/^vill?ai?n$/, 'villain'],
	[/^(contury|county|nation)$/, 'country'],
	[/^(famous last words|funny sentence|sentence)$/, 'funny phrase'],
	[/^(drug|type of drug|pill)$/, 'medicine'],
	[/^(gross substance|goo)$/, 'substance'],
	[/^(activity|pastime|hobbies)$/, 'hobby'],
	[/^(action)$/, 'verb'],
	[/^(title|respected title)$/, 'title'],
	// Broad fallbacks, after the specific ones: "Name B", "Number 1-10", "Animal you picked".
	[/^number\b/, 'number'],
	[/^(girl)$/, 'female name'],
	[/^(boy|guy)$/, 'male name'],
	[/^name\b|\bname$/, 'name'],
	[/^city\b/, 'city'],
	[/^fruit\b/, 'fruit'],
	[/^animal\b/, 'animal'],
	[/^adjective\b/, 'adjective'],
	[/^noun\b/, 'noun'],
	[/^verb\b/, 'verb'],
];
// Leading words that don't change what kind of word is asked for: "Same name", "Your favorite food".
const FILLER = /^(same|the|a|an|your|my|his|her|their|another|other|previous|favou?rite|random|any|some|one|two|three|syllable|type of|kind of|sort of|name of( a| an)?)\s+/;

/** The dictionary key for a prompt, and whether the answer should be plural. */
function tidyPrompt(prompt: string): string {
	let t = prompt
		.normalize('NFKC')
		.toLowerCase()
		.replace(/\//g, ' or ')
		.replace(/\b\d+(st|nd|rd|th)\b/g, ' ')
		.replace(/[0-9()[\]{}"“”#:!?.*]/g, ' ')
		.replace(/,/g, ' ')
		.replace(/\s+/g, ' ')
		.trim();
	for (let prev = ''; prev !== t; ) {
		prev = t;
		t = t.replace(FILLER, '');
	}
	return t;
}

function promptKey(prompt: string, dict: Record<string, unknown>): { key: string; plural: boolean } | null {
	const t = tidyPrompt(prompt);
	if (!t) return null;
	const found = (k: string) => (k && k in dict ? k : null);
	const tryAll = (s: string): string | null => {
		const alias = ALIASES.find(([re]) => re.test(s))?.[1];
		return found(s) ?? (alias ? found(alias) : null) ?? found(rootForm(s));
	};

	// "Noun (an animal)": what's in the brackets is usually the more specific ask.
	const inner = prompt.match(/\(([^)]+)\)?/)?.[1];
	if (inner) {
		const k = found(tidyPrompt(inner)) ?? found(rootForm(tidyPrompt(inner)));
		if (k) return { key: k, plural: false };
	}
	// "Fruit plural", "plural fruit": a plural entry if there is one, else the singular one, pluralised.
	const pl = t.match(/^plural (.+)$/) ?? t.match(/^(.+?) plural$/);
	if (pl) {
		const base = pl[1].trim();
		const k = found(`${base} plural`) ?? found(`plural ${base}`);
		if (k) return { key: k, plural: false };
		const single = tryAll(base);
		if (single) return { key: single, plural: !single.endsWith('s') };
	}

	let key = tryAll(t);
	if (key) return { key, plural: false };
	// "Insects": the singular entry, pluralised.
	if (/s$/.test(t)) {
		// The grammar library sometimes reads a plural as a verb ("objects"), so also try dropping the s.
		const singulars = [(nlp(t).nouns().toSingular().text() as string).toLowerCase(), t.replace(/es$/, ''), t.replace(/s$/, '')];
		for (const singular of singulars) {
			if (!singular || singular === t) continue;
			key = tryAll(singular);
			if (key) return { key, plural: !key.endsWith('s') };
		}
	}
	// "One syllable body part", "Famous landmark name": drop words from the front, then a trailing "name".
	const words = t.split(' ');
	for (let i = 1; i < words.length; i++) {
		key = tryAll(words.slice(i).join(' '));
		if (key) return { key, plural: false };
	}
	if (t.endsWith(' name')) {
		key = tryAll(t.slice(0, -5));
		if (key) return { key, plural: false };
	}
	// Last resort: v4's fuzzy match.
	key = closestKey(rootForm(prompt), Object.keys(dict)).toLowerCase();
	return key && key in dict ? { key, plural: false } : null;
}

/** Help text for a prompt, in the story's language, e.g. "A word that describes something." */
export function getPromptDescription(prompt: string, language: GameLanguage = 'en'): string {
	if (!prompt) return '';
	const rules = rulesFor(language);
	if (rules) return rules.describe(prompt);
	const match = promptKey(prompt, EXPLANATIONS);
	return match ? EXPLANATIONS[match.key] : '';
}

/** A random suggestion for the wand button, in the story's language, or '' when there is none. */
export function getPromptFill(prompt: string, language: GameLanguage = 'en'): string {
	if (!prompt || prompt === 'NaN') return '';
	const rules = rulesFor(language);
	if (rules) return rules.fill(prompt);
	const match = promptKey(prompt, FILLS);
	const list = match ? FILLS[match.key] : undefined;
	if (!list?.length) return '';
	const word = list[Math.floor(Math.random() * list.length)] ?? '';
	if (!match?.plural) return word;
	const plural = (nlp(word).nouns().toPlural().text() as string) || `${word}s`;
	return plural;
}

export function hasAvailableFill(prompt: string, language: GameLanguage = 'en'): boolean {
	return getPromptFill(prompt, language).trim() !== '';
}

const VALIDATION_MESSAGES = { title: 'Add a title.', text: 'Add a text.', blank: 'Add a blank, like (Adjective).' };

/** Throws a user-facing error if a story can't be published yet. The app passes the messages in its own language. */
export function validateLib(title: string, lib: ParsedLib, messages = VALIDATION_MESSAGES): void {
	if (!title.trim()) throw new Error(messages.title);
	if (!lib.parsed_text.join('').trim()) throw new Error(messages.text);
	if (!lib.parsed_prompts.length) throw new Error(messages.blank);
}
