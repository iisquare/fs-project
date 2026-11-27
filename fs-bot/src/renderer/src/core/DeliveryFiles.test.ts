import { describe, expect, it } from 'vitest'
import { withoutDirectories } from './DeliveryFiles'
import type { DeliveredEntry } from './FileRefs'

function entry(path: string, dir = false): DeliveredEntry {
  return {
    name: path.split(/[\\/]/).pop() ?? path,
    path,
    url: '',
    dir,
    source: 'write',
    final: true
  }
}

describe('withoutDirectories', () => {
  it('removes directories from historical entries using their current disk type', () => {
    const files = [entry('D:\\work\\dist'), entry('D:\\work\\dist\\report.md')]

    expect(
      withoutDirectories(files, [
        { path: 'D:\\work\\dist', dir: true },
        { path: 'D:\\work\\dist\\report.md', dir: false }
      ])
    ).toEqual([files[1]])
  })

  it('keeps remote deliveries and entries whose path no longer exists', () => {
    const remote: DeliveredEntry = {
      ...entry(''),
      name: 'report.zip',
      url: 'https://example.test/report.zip'
    }
    const deleted = entry('D:\\work\\deleted.md')

    expect(withoutDirectories([remote, deleted], [])).toEqual([remote, deleted])
  })
})
