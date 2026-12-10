import { describe, it, expect } from 'vitest'
import { render, screen, fireEvent } from '@testing-library/react'
import { ImagePreview, isImageFile } from '../components/ImagePreview'

describe('image preview for attachments', () => {
  it('recognises images by MIME type first, then by file extension', () => {
    expect(isImageFile('image/png', 'x.bin')).toBe(true)
    expect(isImageFile('application/pdf', 'photo.png')).toBe(false)
    expect(isImageFile(null, 'Photo.JPG')).toBe(true)
    expect(isImageFile(undefined, 'slides.pptx')).toBe(false)
    expect(isImageFile(null, null)).toBe(false)
  })

  it('shows the image inline and links to the original in a new tab', () => {
    render(<ImagePreview url="https://cdn.example/a.png" fileName="a.png" />)
    const img = screen.getByAltText('a.png') as HTMLImageElement
    expect(img.src).toBe('https://cdn.example/a.png')
    const link = img.closest('a') as HTMLAnchorElement
    expect(link.href).toBe('https://cdn.example/a.png')
    expect(link.target).toBe('_blank')
    expect(link.rel).toContain('noopener')
  })

  it('falls back to a plain link when the image cannot be loaded', () => {
    render(<ImagePreview url="https://cdn.example/broken.png" fileName="broken.png" />)
    fireEvent.error(screen.getByAltText('broken.png'))
    expect(screen.queryByAltText('broken.png')).not.toBeInTheDocument()
    expect(screen.getByText('broken.png').closest('a')).toHaveAttribute('href', 'https://cdn.example/broken.png')
  })
})
