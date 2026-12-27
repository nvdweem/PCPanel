import { EditSteps, insertCondition, insertValue, leaveOutSigns, typingAt } from './editor-text';

const at = (text: string) => ({ start: text.length, end: text.length });

describe('typing a value', () => {
  it('looks for all words of a name', () => {
    expect(typingAt('default output mu', 17, 'condition')?.phrase?.query).toBe('default output mu');
  });

  it('leaves out what stands before and, or and not', () => {
    const text = 'obs.streaming and default output mu';
    const typing = typingAt(text, text.length, 'condition')!;
    expect(typing.phrase?.query).toBe('default output mu');
    expect(insertValue(text, typing.phrase!, 'audio.defaultOutput.muted', 'condition').text).toBe('obs.streaming and audio.defaultOutput.muted');
  });

  it('leaves out a value it follows', () => {
    const text = 'obs.streaming kitchen lamp';
    expect(typingAt(text, text.length, 'condition')?.phrase?.query).toBe('kitchen lamp');
  });

  it('is nothing in quotes and in plain text', () => {
    expect(typingAt("name == 'spo", 12, 'condition')).toBeNull();
    expect(typingAt('perc', 4, 'text')).toBeNull();
    expect(typingAt('{{ perc', 7, 'text')?.query).toBe('perc');
  });
});

describe('inserting', () => {
  it('makes a complete tag of a value in a text', () => {
    expect(insertValue('Volume ', at('Volume '), 'percent', 'text')).toEqual({ text: 'Volume {{ percent }}', caret: 20 });
    expect(insertValue('{{ perc', { start: 3, end: 7 }, 'percent', 'text').text).toBe('{{ percent }}');
  });

  it('joins a condition to the one before it', () => {
    expect(insertCondition('muted', at('muted'), 'obs.streaming').text).toBe('muted && obs.streaming');
    expect(insertCondition('muted or ', at('muted or '), 'obs.streaming').text).toBe('muted or obs.streaming');
    expect(insertCondition('', at(''), 'obs.streaming').text).toBe('obs.streaming');
  });

  it('leaves the signs out of a condition', () => {
    expect(leaveOutSigns('{{ muted }}', 11)).toEqual({ text: 'muted', caret: 5 });
    expect(leaveOutSigns('{{#if a}}b{{/if}}', 3).text).toBe('{{#if a}}b{{/if}}');
  });
});

describe('undo in the field', () => {
  function typed(steps: EditSteps, from: string, added: string): string {
    let text = from;
    for (const c of added) {
      text += c;
      steps.add({ text, caret: text.length }, true);
    }
    return text;
  }

  it('takes back a word at a time, and something inserted on its own', () => {
    const steps = new EditSteps({ text: '', caret: 0 });
    typed(steps, '', 'one two');
    steps.add({ text: 'one two{{ name }}', caret: 17 }, false);
    expect(steps.undo()?.text).toBe('one two');
    expect(steps.undo()?.text).toBe('one ');
    expect(steps.undo()?.text).toBe('');
    expect(steps.undo()).toBeNull();
    expect(steps.redo()?.text).toBe('one ');
  });
});
