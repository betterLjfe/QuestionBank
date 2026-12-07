# Question Bank Management Platform

`/learn` hiện hỗ trợ tài khoản người học, tiến trình lưu server, lịch sử trả lời, ôn câu sai và phiên luyện tập/thi thử. Xem [phân tích source, schema, API và kiểm thử](LEARNING_PROGRESS.md). Migration 3 tự chạy khi backend khởi động; ngưỡng thành thạo cấu hình bằng `LEARNING_MASTERY_STREAK` (mặc định 3).

Các mô tả MVP bên dưới là tài liệu cũ, cập nhật ngày 2026-11-28.

## Chạy ứng dụng

Yêu cầu Java 21+ và Node.js 20+.

```powershell
cd backend; mvn spring-boot:run
cd frontend; npm install; npm run dev
```

Mở http://127.0.0.1:5173. Backend dùng H2 tại `backend/data/questionbank`; chỉ phù hợp dữ liệu local trong giai đoạn MVP.

MVP hiện hỗ trợ quản lý chứng chỉ, câu hỏi, scenarios và media; Import Center hỗ trợ JSON version 1 với preview, validation, phát hiện trùng, import theo batch, lịch sử và báo cáo lỗi CSV. ZIP/media package, Markdown, CSV, publish và purge chưa được triển khai.

JSON Import tải schema, template và sample tại màn hình Import Center. Các `mediaIds` trong JSON phải trỏ tới media đã upload; bản ghi import luôn ở trạng thái Draft. Xem [`question-import.schema.json`](backend/src/main/resources/import/question-import.schema.json) để biết định dạng.

## Phạm vi hiện tại

- Backend Spring Boot dùng H2 local, schema gồm 7 bảng nghiệp vụ và audit log. Java migration tạo và nâng version database; không dùng SQL init file.
- Frontend React/Vite dùng để tạo chứng chỉ và câu hỏi lựa chọn đơn, rồi gửi duyệt hoặc duyệt.
- Chưa xác nhận tương thích với hệ thống luyện thi bên ngoài; chưa có kết nối production. Import JSON chỉ ghi vào database local.

## Rủi ro và điều kiện trước triển khai

| Vấn đề | Ảnh hưởng | Cách xử lý |
|---|---|---|
| Thiếu source của hệ thống hiện tại | Không xác nhận được tương thích | Cung cấp đường dẫn repository và mẫu dữ liệu đã loại bỏ bí mật |
| Chưa có Publish API | Chưa thể đồng bộ hoặc rollback production | Thống nhất contract, quyền truy cập, version và idempotency trước tích hợp |
| Các dạng câu hỏi chưa có dữ liệu mẫu | Có thể mất ngữ nghĩa đáp án khi normalize | Thu thập fixture cho từng dạng; giữ nguyên raw source; adapter có version |
| Sửa scenario/media ảnh hưởng câu hỏi đã duyệt | Approval không còn đúng nội dung | Vô hiệu approval và kiểm tra lại dependency hash |
| Import file và nội dung không tin cậy | XSS, ZIP Slip, file quá lớn | Validation, sandbox đường dẫn, giới hạn tài nguyên, sanitize khi render |
| Publish lỗi giữa chừng | Production có dữ liệu không nhất quán | Manifest, checkpoint, idempotency và release activation phía server |

## Hồ sơ thiết kế

Database hiện còn **7 bảng nghiệp vụ**: Certifications, Topics, Questions, QuestionTopics, Scenarios, MediaAssets và AuditLogs. Nội dung lưu trực tiếp; tạm hoãn revision history, Import Center và publish production. Audit không thay thế lịch sử nội dung. Chi tiết trong DATABASE_SCHEMA.md.

- [Kiến trúc](ARCHITECTURE.md)
- [Database đề xuất](DATABASE_SCHEMA.md)
- [Canonical Question Schema](QUESTION_SCHEMA.md)
- [API đề xuất](API_SPECIFICATION.md)
- [Định dạng import](IMPORT_FORMAT.md)
- [Quản lý media](MEDIA_MANAGEMENT.md)
- [Luồng publish](PUBLISH_FLOW.md)
- [Phase, task và acceptance criteria](DEVELOPMENT_PLAN.md)
- [Lịch sử thay đổi](CHANGELOG.md)

Các tài liệu là bản thiết kế để duyệt, không phải mô tả tính năng đã hoạt động. Chưa có lệnh chạy hoặc kết quả test ứng dụng.

## Quyết định cần xác nhận

1. Đây là dự án mới hay workspace thiếu source? Nếu có hệ thống luyện thi, cần vị trí source, schema/export mẫu và API contract trước khi chốt tương thích.
2. Duyệt phạm vi phase 0–1 trong DEVELOPMENT_PLAN trước khi thêm framework, dependency hoặc tạo database. Stack chỉ được chốt sau khảo sát bổ sung; chưa mặc định thay thế database hiện có.


## Ghi chú cá nhân trong luyện tập

Sau khi câu trả lời đã được server ghi nhận, người học có thể bấm Edit dưới đáp án/lời giải để sửa ghi chú, thêm ảnh, Lưu hoặc Hủy. Áp dụng cho PRACTICE và REVIEW, không hiện trong MOCK. Ghi chú gắn với tài khoản và câu hỏi, dùng lại ở lần luyện sau. Xóa nội dung rồi Lưu để làm trống ghi chú.

Migration 4 tự tạo bảng `question_notes` và `question_note_images`. Ảnh được chuẩn hóa PNG và lưu dạng BLOB trong database trên server; backup database bao gồm cả ảnh ghi chú. API ảnh yêu cầu token của chủ sở hữu và không cho cache. Giới hạn 20.000 ký tự, 5 ảnh/note, 5 MB/ảnh, 16 triệu pixel/ảnh và tổng ảnh mới tối đa 10 MB mỗi lần lưu. Hỗ trợ PNG/JPEG/GIF (GIF lưu khung đầu). Khi xóa cứng câu hỏi, dữ liệu ghi chú và ảnh được xóa theo bằng khóa ngoại.

Migration 5 t? chuy?n ?nh BLOB c? sang file khi backend kh?i ??ng, gi? nguy?n ID v? endpoint `/api/v1/learning/note-images/{id}/content`. Ch? b? c?t BLOB sau khi copy h?t ?nh th?nh c?ng; n?u l?i, backend d?ng kh?i ??ng v? c? th? ch?y l?i migration. Tr??c khi c?p nh?t, d?ng backend v? backup database. T? phi?n b?n n?y c?n backup/restore ??ng b? **database v? th? m?c ?nh**, c?p quy?n ??c/ghi cho backend v? d?ng persistent volume khi ch?y container. ??i `NOTE_IMAGES_DIR` sau migration c?n di chuy?n c? file ?ang c?.
