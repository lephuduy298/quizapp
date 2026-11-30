# Bước 1 — Backend xác thực

Phạm vi: Task 1 của `docs/superpowers/plans/2026-11-30-security-implementation.md`.

- Người dùng đã yêu cầu triển khai bước 1 ngày 30/11/2026.
- Dùng checkout/nhánh `update/atbm` hiện có; không thay đổi README và outputs có sẵn.
- Không triển khai Task 2–8 trong lượt này, không deploy hoặc đổi key Gemini.
- Backend mới, chưa có baseline test để chạy trước khi tạo bộ kiểm thử.
- Ruling: Giữ nguyên checkout theo chỉ dẫn desktop ưu tiên checkout hiện tại; không tạo worktree mới vì mã backend tách biệt và nhánh hiện tại đã là nhánh làm việc. Rủi ro: cần chỉ stage đúng file của bước 1.
- Ruling: Dùng PostgreSQL test riêng trong Docker, chỉ bind localhost, dữ liệu tmpfs; không dùng database của ứng dụng/dịch vụ khác.
- Ruling: Login IP limit đề xuất 30 request/15 phút, đăng ký 10/15 phút, refresh/logout 120/15 phút; account sai 5 lần/15 phút khóa 15 phút theo spec. Các giá trị bổ sung nhằm hạn chế hash/token abuse; có thể chỉnh sau đo tải.
- Pre-flight: Task 1 cấp user.id/token response cho Task 2; định nghĩa OpenAPI ổn định trước khi nối Android. Task 6 dùng authenticate(request) của bước này.

## Kiểm chứng

- RED: bộ kiểm thử đầu tiên thất bại vì `src/app.ts` chưa tồn tại; sau đó triển khai API và kiểm chứng 21 ca ban đầu qua PostgreSQL thật.
- Bổ sung kiểm tra HTTPS/trusted proxy, migration idempotent và cấu hình: 27 ca qua.
- Rà soát độc lập phát hiện URL database lỗi có thể lộ mật khẩu qua `ERR_INVALID_URL.input`. Viết test tái hiện thất bại rồi bắt lỗi parse, bỏ dữ liệu URL khỏi lỗi cấu hình: test qua.
- Kiểm tra nhánh URL sai mã hóa phát hiện router mặc định phản chiếu path. Test tái hiện thất bại; thêm onBadUrl trả lỗi chung, không log/reflect path: test qua.
- Cuối cùng: `npm ci --no-fund` thành công; npm báo 0 vulnerabilities ở thời điểm cài.
- `npm test`: **28/28 passed**, 2 test files, PostgreSQL 17 trong container localhost, schema ngẫu nhiên mỗi suite.
- `npm run typecheck`: exit 0. `npm run build`: exit 0.
- Smoke test mã build qua HTTP localhost cổng ngẫu nhiên: health/register/login/me/logout/revocation qua; server đóng và schema test được xóa sau kiểm tra.
- Không chạy test Android vì chưa thay đổi mã/dependency Android ở bước này. Chưa triển khai thật, chưa đo tải/TLS production.
- Ruling: Bổ sung `GET /auth/me` tối thiểu để Android bước 2 có thể lấy principal và để kiểm chứng hiệu lực access token; không mở rộng sang dữ liệu học tập.
- Ruling: Bảo vệ cả nhánh router lỗi trước hook và lỗi cấu hình trước listen để thực hiện yêu cầu không lộ secrets; không log exception thô. Chi phí là lỗi vận hành chỉ có mã/thông điệp chung, cần requestId để đối chiếu.
