import { describe, expect, it } from '@jest/globals';
import {
	displayPrompt,
	getPrompt,
	getPromptDescription,
	getPromptFill,
	parseTextToLib,
	previewSegments,
	reconstructLibText,
	storyText,
	validateLib,
	wordCount,
} from '../lib';
import { playerForWord } from '../party';
import { isLowQuality, lettersNeeded } from '../quality';

describe('parseTextToLib', () => {
	it('splits text and blanks, matching the v4 stored format', () => {
		expect(parseTextToLib('In an (Adjective) forest, a man named (Name)…')).toEqual({
			parsed_text: ['In an ', '', ' forest, a man named ', '', '…'],
			parsed_prompts: [{ Adjective: [1] }, { Name: [3] }],
		});
	});

	it('reuses one answer for numbered prompts that repeat', () => {
		const lib = parseTextToLib('(Name 1) met (Name 2). (Name 1) waved.');
		expect(lib.parsed_prompts).toEqual([{ 'Name 1': [1, 5] }, { 'Name 2': [3] }]);
		expect(storyText(lib, ['Sizzle', 'Bubbles'])).toBe('Sizzle met Bubbles. Sizzle waved.');
	});

	it('treats unnumbered repeats as separate words', () => {
		expect(wordCount(parseTextToLib('(Noun) and (Noun)'))).toBe(2);
	});

	it('round-trips through reconstructLibText for editing', () => {
		const text = 'When (Name 1) woke up, (Name 1) saw a (Adjective) (Noun).';
		expect(reconstructLibText(parseTextToLib(text))).toBe(text);
	});
});

describe('playing', () => {
	const lib = parseTextToLib('One (Adjective) day, (Name) ate a (Noun).');

	it('walks prompts in order', () => {
		expect([0, 1, 2].map((i) => getPrompt(lib, i))).toEqual(['Adjective', 'Name', 'Noun']);
		expect(getPrompt(lib, 9)).toBe('');
	});

	it('falls back to the prompt label for unanswered words', () => {
		expect(storyText(lib, ['soggy'])).toBe('One soggy day, Name ate a Noun.');
	});

	it('marks blanks in previews', () => {
		expect(previewSegments(lib, 3)).toEqual(['One ', null, ' day, ']);
	});

	it('turns line breaks into spaces in previews', () => {
		const lines = parseTextToLib('\nThis year, I, (Name), promise to:\n\n1. (Verb) more');
		expect(previewSegments(lines, 5)).toEqual(['This year, I, ', null, ', promise to: 1. ', null, ' more']);
	});

	it('strips repeat numbers for display', () => {
		expect(displayPrompt('Body part 1')).toBe('Body part');
	});
});

describe('hints and suggestions', () => {
	it('describes known word types', () => {
		expect(getPromptDescription('Adjective')).toBe('A word that describes something.');
		expect(getPromptDescription('Name 1')).toMatch(/name/i);
	});

	it('suggests a word for known types and nothing for unknown ones', () => {
		expect(getPromptFill('Adjective').length).toBeGreaterThan(0);
		expect(getPromptFill('Xyzzy')).toBe('');
	});
});

describe('validateLib', () => {
	it('requires a title, text and at least one blank', () => {
		expect(() => validateLib('', parseTextToLib('A (Noun)'))).toThrow('Add a title.');
		expect(() => validateLib('Hi', parseTextToLib('No blanks here'))).toThrow(/blank/);
		expect(() => validateLib('Hi', parseTextToLib('A (Noun)'))).not.toThrow();
	});
});

describe('party turns', () => {
	it('rotates players every N words', () => {
		expect([0, 1, 2, 3, 4, 5].map((i) => playerForWord(i, 3, 1))).toEqual([0, 1, 2, 0, 1, 2]);
		expect([0, 1, 2, 3, 4].map((i) => playerForWord(i, 2, 2))).toEqual([0, 0, 1, 1, 0]);
	});
});

describe('low-quality stories', () => {
	it('hides stories that are only blanks or a few letters', () => {
		expect(isLowQuality(parseTextToLib('(Noun) (Verb) (Name)'))).toBe(true);
		expect(isLowQuality(parseTextToLib('Alphonse asked (Noun)'))).toBe(true);
	});

	it('hides stories that are mostly blanks', () => {
		const text = 'Once upon a time there was a dragon who '.concat('(Noun) '.repeat(20));
		expect(isLowQuality(parseTextToLib(text))).toBe(true);
	});

	it('keeps real stories visible', () => {
		const text = 'One (Adjective) afternoon, (Name) and their cousin (Name) were exploring the (Adjective) woods near their house.';
		expect(lettersNeeded(parseTextToLib(text))).toBe(0);
	});

	it('counts letters in any language but not emoji or digits', () => {
		expect(lettersNeeded(parseTextToLib('Ein Spitznasenbäär der sich (Name) nennt und gerne Kuchen isst'))).toBe(0);
		expect(isLowQuality(parseTextToLib('😄😄😄 12345 (Noun)'))).toBe(true);
	});
});
