import { strToU8, zipSync } from 'fflate'

export const SAMPLE_TREE_TEXT = `Ten_Khoa_Hoc/
├── 01_Chuong_1_Gioi_thieu/
│   ├── 01_Bai_1_Tong_quan/
│   │   ├── 01_bai_giang.mp4        # Video bài giảng (≤ 2 GB)
│   │   ├── 01_bai_giang.vtt        # Phụ đề cùng tên gốc → tự ghép cặp (.vtt/.srt ≤ 5 MB)
│   │   └── 02_slide_bai_giang.pdf  # Tài liệu PDF/DOCX/PPTX (≤ 20 MB)
│   └── 02_Bai_2_Tai_lieu_doc/
│       └── 01_tom_tat_kien_thuc.md # Tài liệu Markdown/JSON (≤ 5 MB)
└── 02_Chuong_2_Thuc_hanh/
    └── 01_Bai_1_Vi_du_minh_hoa/
        ├── 01_demo_thuc_hanh.mp4
        └── 01_demo_thuc_hanh.vi.srt`

const GUIDE_LESSON_1 = `# Hướng dẫn thay thế Video & Phụ đề (Bài 1)

1. Thay tệp này bằng video bài giảng của bạn (ví dụ: \`01_bai_giang.mp4\`).
2. Nếu có phụ đề, đặt cạnh video với **cùng tên gốc**:
   - \`01_bai_giang.mp4\` ↔ \`01_bai_giang.vtt\` (hoặc \`01_bai_giang.vi.srt\`)
3. Có thể thêm tài liệu bổ trợ như \`02_slide.pdf\`, \`03_bai_doc.docx\`, \`04_trinh_chieu.pptx\`.
4. Xóa tệp \`.md\` hướng dẫn này nếu không muốn import thành nội dung bài học.
`

const GUIDE_LESSON_2 = `# Tài liệu đọc mẫu (Bài 2)

- Giữ tiền tố số \`01_\`, \`02_\` ở tên Chương, tên Bài học và tên Tệp để hệ thống sắp xếp đúng thứ tự tự nhiên (\`01, 02, ..., 10\`).
- Nên đặt mỗi bài học ở đúng 3 tầng: \`Khoa_hoc / Chuong / Bai_hoc / Tep\`.
`

const GUIDE_LESSON_3 = `# Bài tập / Thực hành mẫu (Chương 2 - Bài 1)

- Đặt tên thư mục ngắn gọn, rõ nghĩa; tên thư mục sẽ tự động trở thành tiêu đề Chương và Bài học trên màn hình xem trước.
- Khi nén lại thành \`.zip\`: có thể nén trực tiếp thư mục \`mau-khoa-hoc\` hoặc các thư mục \`01_Chuong_...\` ở cấp gốc; hệ thống tự bỏ qua \`__MACOSX\`, \`.DS_Store\` và chặn các tệp thực thi (\`.exe\`, \`.bat\`, \`.sh\`, ...).
- Khuyến nghị tệp \`.zip\` dưới 500 MB; nếu có nhiều video nặng, hãy dùng nút **"Chọn thư mục"** để tải thẳng không cần nén.
`

/**
 * Generates an in-memory sample `.zip` archive illustrating the expected
 * folder naming convention (`Module / Lesson / File`) for Admin bulk import.
 */
export function buildSampleCourseZip(): Uint8Array {
  return zipSync({
    'mau-khoa-hoc/01_Chuong_1_Gioi_thieu/01_Bai_1_Tong_quan/01_huong_dan_thay_video_va_phu_de.md':
      strToU8(GUIDE_LESSON_1),
    'mau-khoa-hoc/01_Chuong_1_Gioi_thieu/02_Bai_2_Tai_lieu_doc/01_tai_lieu_mau.md':
      strToU8(GUIDE_LESSON_2),
    'mau-khoa-hoc/02_Chuong_2_Thuc_hanh/01_Bai_1_Vi_du_minh_hoa/01_bai_tap_mau.md':
      strToU8(GUIDE_LESSON_3),
  })
}

export function downloadSampleCourseZip(filename = 'mau-import-khoa-hoc.zip'): void {
  const bytes = buildSampleCourseZip()
  const copy = new Uint8Array(bytes.byteLength)
  copy.set(bytes)
  const blob = new Blob([copy], { type: 'application/zip' })
  const url = URL.createObjectURL(blob)
  try {
    const a = document.createElement('a')
    a.href = url
    a.download = filename
    document.body.appendChild(a)
    a.click()
    a.remove()
  } finally {
    URL.revokeObjectURL(url)
  }
}
