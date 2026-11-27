import { describe, expect, it } from 'vitest'
import { deliveredTimeline } from './FileRefs'
import type { ChatMessage, ChatToolCall } from '@renderer/stores/chat'

function call(name: string, args: string, result: string): ChatToolCall {
  return {
    id: `${name}-${result}`,
    name,
    args,
    status: 'success',
    result,
    duration: 1,
    scope: 'local',
    label: name
  }
}

function message(content: string, calls: ChatToolCall[]): ChatMessage {
  return {
    id: content,
    parentId: '',
    role: 'assistant',
    content,
    reasoning: '',
    status: 'done',
    createdAt: '2026-11-24T00:00:00.000Z',
    rounds: [{ content: '', reasoning: '', calls }],
    mentions: []
  }
}

describe('deliveredTimeline for one reply', () => {
  it('keeps only the deliveries made by that reply', () => {
    const first = message('已生成报告：report.md', [
      call(
        'file_op',
        JSON.stringify({ action: 'write', path: 'report.md' }),
        '已写入 D:\\work\\report.md（12 字节）'
      )
    ])
    const second = message('已完成', [
      call(
        'file_op',
        JSON.stringify({ action: 'write', path: 'other.md' }),
        '已写入 D:\\work\\other.md（8 字节）'
      )
    ])

    expect(deliveredTimeline([first]).map((file) => file.name)).toEqual(['report.md'])
    expect(deliveredTimeline([second]).map((file) => file.name)).toEqual(['other.md'])
  })

  it('marks a file named by the reply as its final delivery', () => {
    const reply = message('最终文件是 report.md。', [
      call(
        'file_op',
        JSON.stringify({ action: 'write', path: 'report.md' }),
        '已写入 D:\\work\\report.md（12 字节）'
      )
    ])

    expect(deliveredTimeline([reply])[0]?.final).toBe(true)
  })

  it('keeps intermediate files out of the final delivery filter', () => {
    const reply = message('最终文件是 report.md。', [
      call(
        'file_op',
        JSON.stringify({ action: 'write', path: 'draft.md' }),
        '已写入 D:\\work\\draft.md（8 字节）'
      ),
      call(
        'file_op',
        JSON.stringify({ action: 'write', path: 'report.md' }),
        '已写入 D:\\work\\report.md（12 字节）'
      )
    ])

    const finalFiles = deliveredTimeline([reply])
      .filter((file) => file.final)
      .map((file) => file.name)

    expect(finalFiles).toEqual(['report.md'])
  })

  it('excludes directories from the delivery timeline', () => {
    const reply = message('交付目录：D:\\work\\dist', [
      call(
        'file_op',
        JSON.stringify({ action: 'write', path: 'dist/result.txt' }),
        '已写入 D:\\work\\dist\\result.txt（12 字节）'
      ),
      call('some_tool', '{}', JSON.stringify({ path: 'D:\\work\\dist', type: 'directory' }))
    ])

    expect(deliveredTimeline([reply]).map((file) => file.path)).toEqual([
      'D:\\work\\dist\\result.txt'
    ])
  })
})
