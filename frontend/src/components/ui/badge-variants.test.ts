import { describe, expect, it } from 'vitest'
import { badgeVariants } from './badge-variants'

describe('badgeVariants', () => {
  it('generates expected Tailwind classes for all variants', () => {
    expect(badgeVariants()).toContain('bg-blue-100')
    expect(badgeVariants({ variant: 'secondary' })).toContain('bg-gray-100')
    expect(badgeVariants({ variant: 'success' })).toContain('bg-green-100')
    expect(badgeVariants({ variant: 'warning' })).toContain('bg-amber-100')
    expect(badgeVariants({ variant: 'destructive' })).toContain('bg-red-100')
    expect(badgeVariants({ variant: 'outline' })).toContain('bg-transparent')
  })
})
