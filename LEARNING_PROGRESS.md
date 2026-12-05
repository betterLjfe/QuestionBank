# Learning Progress & Review

## Cập nhật câu đáp án ảnh (2026-12-03)

Câu hotspot/drag_drop chưa có đáp án cấu trúc nhưng có ảnh đáp án được hỗ trợ tự đánh giá: Hiện đáp án → Tôi đúng/Tôi sai → Lưu tự đánh giá. Kết quả được lưu vào lịch sử và tiến trình, bao gồm ôn câu sai. UI ghi rõ đây là tự đánh giá; câu có đáp án cấu trúc vẫn chấm tự động. Với loại tự đánh giá, ảnh được phép hiện ngay cả trong phiên MOCK để người học đối chiếu. Quy tắc này thay thế các mô tả cũ bên dưới về việc cấm tự đánh giá câu ảnh.

## Khảo sát source trước triển khai

| Thành phần | Hiện trạng | Cách tái sử dụng |
|---|---|---|
| Frontend | React 19, TypeScript, Vite; `main.tsx` tách `/learn` khỏi quản trị | Giữ entry point, CSS, MarkdownPreview, media và danh mục chứng chỉ |
| Backend | Spring Boot MVC, JDBC `Store`, H2, Java migration version 1–2 | Giữ stack, giao dịch Spring và mapper JSON; thêm migration 3 |
| Danh mục | `certifications`; `topics` có parent; `question_topics` nhiều–nhiều | Bộ đề = certification, chủ đề = topic. Không tạo Exam/Category thay thế |
| Question/Answer | `questions.content_json` chứa stem, interaction, answer, explanation; liên kết scenario/media, soft-delete | Chấm schema hiện có; tiến trình chỉ tham chiếu question ID |
| Các bảng khác | scenarios, media_assets, audit_logs, import_batches, import_batch_items | Giữ nguyên; audit/import không thay thế lịch sử làm bài |
| Xác thực | Một admin cấu hình trong môi trường; token trong bộ nhớ; GET công khai | Giữ auth admin; thêm tài khoản/token riêng cho người học, không cấp quyền quản trị |
| Submit | `/questions/{id}/submit` là gửi duyệt nội dung | Không đổi nghĩa endpoint; nộp đáp án dùng `/learning/sessions/{id}/answers` |
| Chấm điểm | LearnerApp so sánh optionIds ở client; hotspot/câu có hình giải thích cho tự đánh dấu | Chuyển chấm điểm về server; bỏ tự xác nhận điểm |
| Phiên học | Nhóm 50 câu theo hậu tố số externalId; sessionStorage chứa nội dung, đáp án và vị trí | Danh sách ID, vị trí, bản nháp và trạng thái lưu server; xáo trộn trong nhóm đã chọn |
| Loại câu | Validator nhận 10 loại; UI học chủ yếu render lựa chọn và tự đánh giá | Input có cấu trúc và grader cho cả 10 loại |

`topics` và `question_topics` đã có nhưng source chưa có luồng quản trị gán chủ đề hoàn chỉnh. Bộ lọc học tập dùng quan hệ đang có, không suy diễn topic từ tags/categories JSON. Khi chưa gán topic vẫn học toàn bộ bộ đề được.

## Dữ liệu và tính nhất quán

Migration 3 chỉ thêm dữ liệu chưa có:

- `learner_users`: username duy nhất; PBKDF2-HMAC-SHA256, salt riêng, 210.000 vòng; không lưu mật khẩu thô.
- `learner_tokens`: hash của token ngẫu nhiên 256 bit, hết hạn sau 7 ngày. Nhiều token cho cùng tài khoản hỗ trợ nhiều thiết bị và restart server; logout thu hồi token hiện tại.
- `practice_sessions`: user, certification/topic, mode, status, danh sách question ID theo thứ tự, vị trí, draft, optimistic version và idempotency key.
- `answer_history`: user/question/session, đáp án JSON, kết quả server, durationMs, answeredAt phía server, contentHash và feedback lúc chấm. Không có API ghi đè/xóa lịch sử.
- `question_progress`: khóa chính `(user_id,question_id)`, số đúng/sai, chuỗi đúng, trạng thái và thời điểm gần nhất. Không sao chép câu hỏi.

NEW được suy ra khi chưa có progress; không tạo hàng rỗng cho mọi user/question. Feedback lưu đáp án chuẩn và giải thích của lần chấm để lịch sử không đổi khi đáp án nguồn được sửa; không sao chép toàn bộ câu hỏi.

Mutation phiên/lịch sử/tiến trình dùng transaction và khóa hàng user bằng `FOR UPDATE`, tuần tự hóa thao tác cùng người học trên nhiều phiên/thiết bị. Một câu chỉ nộp một lần trong một phiên, luyện lại tạo phiên mới. Unique `(session_id,question_id)` ngăn double-click với hai key khác nhau.

Tạo phiên và nộp đáp án yêu cầu `requestKey` 8–80 ký tự, scope theo user. Retry cùng payload trả phiên hiện tại; cùng key khác payload trả 409. PATCH dùng `version`, bản ghi cũ trả 409 để tải lại. Phiên COMPLETED không mở lại để sửa lịch sử.

Index bao phủ user/thời điểm của phiên và lịch sử, user/question/thời điểm, user/trạng thái danh sách ôn; tái sử dụng index certification/status/deleted và topic/question. Foreign key bảo vệ tham chiếu. Không cho xóa certification đã có phiên học. Soft-delete câu hỏi giữ lịch sử/tổng đúng-sai nhưng loại câu đó khỏi ngân hàng đang học và danh sách ôn.

## Chấm điểm và trạng thái

| Loại | Payload `answer` | Quy tắc |
|---|---|---|
| single_choice / multiple_choice | `{"optionIds":["a"]}` | Khớp tập ID đầy đủ, không ID trùng hoặc đáp án một phần |
| yes_no / true_false | `{"values":{"s":true}}` | Đủ statement ID, giá trị boolean |
| ordering | `{"orderedIds":["a","b"]}` | Khớp thứ tự |
| matching | `{"pairs":[{"leftId":"a","rightId":"x"}]}` | Tập cặp chính xác, không phụ thuộc thứ tự gửi |
| drag_drop | `{"placements":[{"itemId":"a","targetId":"x"}]}` | Tập placement chính xác; UI select/multi-select hỗ trợ allowReuse |
| dropdown | `{"selections":{"s":"a"}}` | Đủ slot, khớp option ID |
| fill_blank | `{"values":{"s":"Azure"}}` | Một trong acceptedValues, trim; mặc định phân biệt hoa/thường, `interaction.caseSensitive=false` để bỏ phân biệt |
| hotspot | `{"points":[{"x":0.2,"y":0.3}]}` | Tọa độ 0–1; một điểm/vùng chuẩn; ghép một–một kể cả vùng chồng nhau |

Không dùng correctness/score do frontend gửi. Validator hiện có xác minh đáp án chuẩn trước khi chấm. Câu thiếu cấu trúc vẫn hiện danh mục với cảnh báo nhưng không vào phiên chấm điểm. Câu bị sửa sau lúc tải trả 409 theo contentHash. Câu bị xóa/archive có thể bỏ qua/kết thúc phiên, không tự ghi nhận sai.

- Sai → WRONG, tăng wrongCount, reset correctStreak.
- Đúng và chưa từng sai → CORRECT.
- Đúng và từng sai → REVIEWING; đủ ngưỡng → MASTERED.
- MASTERED sai lại → WRONG.
- Danh sách ôn chỉ có WRONG/REVIEWING; MASTERED giữ lịch sử.

Ngưỡng mặc định 3, cấu hình `LEARNING_MASTERY_STREAK` hoặc `app.learning.mastery-streak`, phải dương. Thay đổi áp dụng vào lần nộp tiếp theo, không tự viết lại trạng thái cũ.

## API và giao diện

Prefix `/api/v1/learning`. Các API đọc/ghi dữ liệu cá nhân lấy user từ bearer token; không dùng user ID do client gửi làm chủ sở hữu.

| Method | Path | Chức năng |
|---|---|---|
| POST | `/register`, `/login` | username/password → token người học |
| POST | `/logout` | Thu hồi token hiện tại |
| GET | `/progress?certificationId=&topicId=` | Câu duy nhất đã làm, số lượt, đúng/sai, accuracy, completion, reviewCount, lần làm gần nhất |
| GET | `/topics?certificationId=...` | Chủ đề sẵn có |
| GET | `/questions?certificationId=&topicId=&review=true&page=1` | Danh mục/trạng thái, trang 50 câu, không gửi đáp án |
| GET / POST | `/sessions` | Lịch sử phân trang / tạo phiên |
| GET / PATCH | `/sessions/{id}` | Đọc phiên và history / lưu vị trí, draft, pause, resume, complete |
| GET | `/sessions/{id}/questions/{questionId}` | Câu thuộc phiên, không chứa đáp án/giải thích |
| POST | `/sessions/{id}/answers` | Chấm và trả phiên cập nhật |

Tạo phiên: `{requestKey,certificationId,topicId?,mode?,random?,offset?,limit?}`. Limit mặc định 50, tối đa 500. Nộp: `{requestKey,questionId,contentHash,answer,durationMs}`. PATCH: `{version,currentIndex?,draft?,status?}`. Session list dùng `page`, 50 hàng/trang.

`/learn` có đăng ký/đăng nhập, lọc chứng chỉ/chủ đề, tổng tiến trình, câu sai, tạo phiên và lịch sử. Chọn phiên chưa hoàn tất để tiếp tục từ vị trí server. Draft tự lưu sau 700 ms không thay đổi, và khi chuyển câu/tạm dừng/kết thúc. Chỉ báo đã lưu khi server xác nhận; đóng ứng dụng hoặc mất mạng trước xác nhận có thể mất draft chưa gửi. Duration là thời gian phía client từ lúc mở câu trong lần truy cập hiện tại, không phải bộ đếm chống gian lận.

PRACTICE/REVIEW trả feedback mỗi câu. MOCK ẩn kết quả/feedback tới lúc hoàn tất. Điểm phiên = số đúng/tổng câu phiên, câu chưa trả lời liệt kê riêng. Accuracy = lượt đúng/tổng lượt chấm. Completion = câu duy nhất đã làm/tổng câu đang tồn tại trong bộ lọc; mẫu số gồm cả câu thiếu cấu trúc nên cần sửa chúng để đạt 100%.

Thi thử phục vụ học tập, không phải thi có giám sát: các GET quản trị/ngân hàng cũ vẫn công khai như trước. API học tập không gửi đáp án trước khi chấm nhưng không chống việc tra đáp án qua API cũ.

Không nhập điểm từ `learner-attempts-v2` trong sessionStorage: không có danh tính xác thực và được chấm ở client. Không chuyển đổi hay sửa dữ liệu câu hỏi nguồn. Không thêm framework/dependency, Redis, queue hoặc AI.

## Vận hành và kiểm thử

Chạy backend/frontend theo README. Migration 3 tự áp dụng khi backend khởi động. Các thiết bị phải truy cập cùng backend/database; repo vẫn bind localhost theo cấu hình hiện có. HTTPS và địa chỉ mạng thuộc cấu hình môi trường triển khai.

```powershell
cd backend
mvn test
cd ../frontend
npm test
npm run build
```

Kiểm thử dùng H2 in-memory, không ghi database hiện tại. Trong sandbox chỉ đọc Maven cache đã dùng `mvn -o "-Daether.syncContext.named.factory=noop" test`.

Kết quả: 24 test backend (gồm 7 test import cũ), 8 test frontend, build TypeScript/Vite thành công. Bao phủ 10 grader, transitions/ngưỡng, isolation, retry/conflicting keys, submit đồng thời, rollback sau lỗi SQL, optimistic conflict, pause/resume, archive, token và HTTP thực tế giữa hai lần đăng nhập.

Visual QA chưa thực hiện được: công cụ trình duyệt báo `The browser access host is unavailable`. Component test không thay thế visual QA.
