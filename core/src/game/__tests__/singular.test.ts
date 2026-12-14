import { describe, expect, it } from 'vitest';
import { parseTextToLib, storyText } from '../lib';

const story = (text: string, ...answers: string[]) => storyText(parseTextToLib(text), answers);

describe('a count of one makes the next noun singular (English)', () => {
	it.each([
		['I have (Number) dogs.', '1', 'I have 1 dog.'],
		['I have (Number) dogs.', 'one', 'I have one dog.'],
		['I have (Number) dogs.', 'One', 'I have One dog.'],
		['I have (Number) dogs.', '2', 'I have 2 dogs.'],
		['I have (Number) dogs.', '11', 'I have 11 dogs.'],
		['She ate (Number) big juicy bananas!', '1', 'She ate 1 big juicy banana!'],
		['(Number) buses and a car', '1', '1 bus and a car'],
		['(Number) geese', '1', '1 goose'],
		['(Number) Purple elephants', '1', '1 Purple elephant'],
		['(Number) of the dogs', '1', '1 of the dogs'],
		['(Number) pants', '1', '1 pants'],
		['(Number) dog', '1', '1 dog'],
		['(Number) apple pies', 'one', 'one apple pies'], // a noun before the noun stops it, so verbs aren't changed
		['(Number) dog chases cats', '1', '1 dog chases cats'],
		['Wait (Number) hours.', '1', 'Wait 1 hour.'],
	])('%s with %s', (text, n, expected) => expect(story(text, n)).toBe(expected));

	it('fixes a filled plural blank after the count', () => {
		expect(story('I saw (Number) (Plural noun).', '1', 'cats')).toBe('I saw 1 cat.');
		expect(story('I saw (Number) (Adjective) (Plural noun).', '1', 'fluffy', 'cats')).toBe('I saw 1 fluffy cat.');
		expect(story('I saw (Number) (Plural noun).', '3', 'cats')).toBe('I saw 3 cats.');
	});

	it('leaves an unfilled blank showing its prompt', () => {
		expect(story('I saw (Number) (Plural noun).', '1')).toBe('I saw 1 Plural noun.');
	});

	it('only applies to English stories', () => {
		const lib = { ...parseTextToLib('Jeg har (Tall) hunder.'), language_code: 'nb' as const };
		expect(storyText(lib, ['1'])).toBe('Jeg har 1 hunder.');
	});
});
