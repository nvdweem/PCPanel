import { Command } from '../../models/generated/backend.types';
import { followedCondition } from './followed-state';
import { readCondition } from './value-rows';

const of = (action: Record<string, unknown>, follows?: string): string => followedCondition([action as unknown as Command], follows);

describe('what a control follows, as a condition', () => {
  const cases: [Record<string, unknown>, string, string][] = [
    [{ _type: 'volume.process-mute', processName: ['C:\\Apps\\Firefox.exe'] }, "audio.app.get('firefox').muted", 'audio.app-muted'],
    [{ _type: 'volume.focus-mute' }, 'focusApp.muted', 'audio.focus-muted'],
    [{ _type: 'volume.device-mute', deviceId: '' }, 'audio.defaultOutput.muted', 'audio.output-muted'],
    [{ _type: 'volume.device-mute', deviceId: 'defaultInput' }, 'audio.defaultInput.muted', 'audio.mic-muted'],
    [{ _type: 'volume.device-mute', deviceId: 'alsa.x' }, "audio.device.get('alsa.x').muted", 'audio.device-muted'],
    [{ _type: 'keyboard.media', button: 'playPause' }, 'media.paused', 'media.paused'],
    [{ _type: 'obs.action', action: 'TOGGLE_RECORD_PAUSE' }, 'obs.recordingPaused', 'obs.recording-paused'],
    [{ _type: 'obs.action', action: 'TOGGLE_VIRTUAL_CAM' }, 'obs.virtualCam', 'obs.camera'],
    [{ _type: 'discord.mute', target: 'self' }, 'discord.selfMuted', 'discord.muted'],
    [{ _type: 'wavelink.change-mute', commandType: 'Mix', id1: 'a', id2: 'b' }, "wl.channel.get('a').mix.get('b').muted", 'wavelink.channel-mix-muted'],
    [{ _type: 'sonar.mute', channel: 'Game', mix: 'streaming' }, "sonar.channel.get('game').mix.get('stream').muted", 'sonar.mix-muted'],
    [{ _type: 'profile.switch', profile: 'Work' }, "profile == 'Work'", 'pcpanel.profile'],
    [{ _type: 'profile.select-bank', bank: 'Two' }, "bank.name == 'Two'", 'pcpanel.bank'],
  ];
  for (const [action, condition, row] of cases) {
    it(`${action['_type']} gives ${condition}, a line of the list`, () => {
      expect(of(action)).toBe(condition);
      expect(readCondition(condition)?.row.key).toBe(row);
    });
  }

  it('takes the entity a Home Assistant action follows', () => {
    expect(of({ _type: 'homeassistant.action' }, 'light.desk')).toBe("ha.entity.get('light.desk').on");
  });

  it('is so when any of several apps is muted', () => {
    expect(of({ _type: 'volume.process', processName: ['a', 'b'] })).toBe("audio.app.get('a').muted || audio.app.get('b').muted");
  });

  it('is about the control itself for anything else', () => {
    expect(of({ _type: 'volume.process', processName: ['Discord.exe|renderer'] })).toBe('panel.target.muted');
    expect(of({ _type: 'streamdeck.action', actionId: 'x' })).toBe('panel.target.on');
    expect(followedCondition([])).toBe('panel.target.muted');
    expect(readCondition('panel.target.on')?.row.key).toBe('pcpanel.this-on');
  });

  it('passes over an action that has nothing to follow', () => {
    expect(followedCondition([{ _type: 'program.run' }, { _type: 'volume.focus' }] as unknown as Command[])).toBe('focusApp.muted');
  });
});
