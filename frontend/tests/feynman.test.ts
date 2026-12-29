import assert from 'node:assert/strict';
import { test } from 'node:test';
import { countSentences, errorMessage, openMisconceptions } from '../src/learning/feynman.ts';

test('sentences are counted for the editor', () => {
  assert.equal(countSentences(''), 0);
  assert.equal(countSentences('  \n '), 0);
  assert.equal(countSentences('TCP is reliable. it resends lost data! Really? It orders\nthe data it receives'), 3);
});

test('only open misconceptions are to be revisited', () => {
  const memories = [
    { id: '1', memoryType: 'MISCONCEPTION', resolutionStatus: 'OPEN' },
    { id: '2', memoryType: 'MISCONCEPTION', resolutionStatus: 'RESOLVED' },
    { id: '3', memoryType: 'EFFECTIVE_STRATEGY', resolutionStatus: null },
  ];
  assert.deepEqual(openMisconceptions(memories).map((m) => m.id), ['1']);
});

test('errors show the reason of the server, but no internals', () => {
  assert.equal(errorMessage({ response: { status: 409, data: { error: 'This session has expired' } } }), 'This session has expired');
  assert.equal(errorMessage({ response: { status: 503, data: { error: 'not available' } } }), 'not available');
  assert.match(errorMessage({ response: { status: 500, data: { error: 'Internal Server Error' } } }), /went wrong/);
  assert.match(errorMessage(new Error('Network Error')), /could not be reached/);
});
