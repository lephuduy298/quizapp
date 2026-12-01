# QuizAI backend — bước 1

Đã có đăng ký/đăng nhập, Argon2id + salt riêng, khóa đăng nhập tạm thời, access/refresh token, xoay token, phát hiện refresh reuse và logout. Đây là backend độc lập; Android vẫn dùng đăng nhập local cho tới bước 2.

Yêu cầu: Node.js 22.12+ (nhánh LTS 22 hoặc 24), npm, **MySQL 8.4 LTS**. Docker Compose dùng cho database **test riêng**, không phải cấu hình dữ liệu production.

## Cài đặt và chạy local

Tại thư mục `backend`:

```powershell
npm ci
Copy-Item .env.example .env
```

Sửa `DATABASE_URL` trong `.env` sang database local dành cho ứng dụng, rồi:

```powershell
npm run migrate
npm run dev
```

Mặc định API ở `http://127.0.0.1:3000`. `/health` kiểm tra cả kết nối MySQL. Tạo database/user MySQL trước khi migrate; có thể quản lý bằng MySQL Workbench. Migration dùng named lock để ngăn chạy đồng thời, mỗi `CREATE TABLE IF NOT EXISTS` có thể chạy lại sau gián đoạn. MySQL DDL tự commit, nên không rollback nguyên migration nhiều bảng. Không tự migrate lúc server khởi động; tài khoản chạy migration cần quyền DDL, tài khoản runtime chỉ cần SELECT/INSERT/UPDATE/DELETE trên các bảng auth. Không dùng root làm runtime.

Để thử nhanh với MySQL test thay vì tự cài database:

```powershell
docker compose -p quizai-auth-mysql up -d --wait
```

Đặt `DATABASE_URL=mysql://quizai_test:local_test_only@127.0.0.1:53306/quizai_auth_test` trong `.env`, chạy migrate/dev như trên. Đây là credential công khai chỉ dành cho localhost test. Database test dùng tmpfs, không bền khi dừng container; tuyệt đối không dùng lưu dữ liệu thật. Nếu đã cài MySQL riêng, URL thường có dạng `mysql://quizai:mat_khau@127.0.0.1:3306/quizai`; mã hóa URL các ký tự đặc biệt trong username/password.

Backend dùng InnoDB, `DATETIME(3)` với driver UTC và `utf8mb4_0900_bin` để không gộp tài khoản có/không dấu. Cấu hình giờ server database UTC. Tất cả transaction xác thực dùng READ COMMITTED và khóa dòng cho bộ đếm/phiên; refresh đang đợi khóa phải đọc trạng thái mới nhất.

## API

Chi tiết request/response tại [openapi.yaml](openapi.yaml).

| API | Hành vi |
|---|---|
| `POST /auth/register` | `{username,password}`, trả 201 + user; chưa cấp token |
| `POST /auth/login` | Trả user, accessToken, refreshToken và hạn ISO 8601 |
| `POST /auth/refresh` | `{refreshToken}`, xoay cả hai token |
| `POST /auth/logout` | `{refreshToken}` hoặc `{}` kèm Bearer; không dùng cả hai |
| `GET /auth/me` | Bearer còn hiệu lực, trả tài khoản hiện tại |

- Username trim/lowercase, 1–64 ký tự chữ/số Unicode hoặc `_ . -` (không có khoảng trắng ở giữa). Mật khẩu đăng ký 15–128 Unicode code points, giữ nguyên khoảng trắng.
- Argon2id: memory 19 MiB, iterations 2, parallelism 1; thư viện tự tạo salt riêng. Unknown username vẫn chạy verify với dummy hash.
- Sai 5 lần trong 15 phút: khóa đăng nhập tài khoản 15 phút, lần sai thứ 5 trả 429 + Retry-After; không thu hồi các phiên đã đăng nhập. Đăng nhập đúng reset bộ đếm. Cả IP/account counters ở MySQL, giữ qua restart.
- IP limits/15 phút: login 30, register 10, refresh/logout 120 mỗi loại. Request lỗi schema không chạy hash và không tính bộ đếm này; reverse proxy cần giới hạn traffic/body/connection tổng khi triển khai công khai.
- Token ngẫu nhiên 32 byte; server chỉ lưu SHA-256. SHA-256 chỉ dùng cho token entropy cao, không dùng cho mật khẩu. Access 15 phút, refresh tối đa tuyệt đối 7 ngày; access mới không vượt quá hạn phiên.
- Refresh cũ dùng lại thu hồi toàn bộ phiên. Android phải gộp refresh đồng thời, không tự retry khi không chắc server đã xoay token. Logout bằng refresh token hiện tại hoặc đã dùng đều thu hồi được phiên; token lạ trả 204. Logout bằng Bearer đã thu hồi/hết hạn trả 401.
- Toàn bộ response `Cache-Control: no-store`. Log chỉ có requestId/status và sự kiện lỗi chung, không có payload, Authorization, URL query hoặc token.

## Kiểm thử

```powershell
docker compose -p quizai-auth-mysql up -d --wait
npm test
npm run typecheck
npm run build
```

Test tạo database tên ngẫu nhiên `quizai_auth_test_<id>_test` trên MySQL localhost, tự xóa đúng database đó; không truncate dữ liệu ứng dụng khác. `TEST_DATABASE_URL` chỉ nhận host localhost/127.0.0.1 và tên database kết thúc `_test`. Mặc định là database Docker test nói trên. File `test/init-mysql.sql` cấp cho user test quyền tạo/xóa database theo tiền tố này, không dùng user này cho runtime production. App restart test tạo lại instance với cùng DB; các test cạnh tranh thực hiện transaction MySQL thật, không giả lập database.

```powershell
docker compose -p quizai-auth-mysql down
```

Lệnh dừng trên chỉ dành cho project test này và làm mất dữ liệu test trong tmpfs.

## Triển khai HTTPS

- Build bằng `npm ci` và `npm run build`, giữ cả `dist/` và `migrations/`. Chạy `npm run migrate` trước khi khởi động phiên bản mới; `npm start` chạy mã build.
- Đặt `NODE_ENV=production`, `HOST=127.0.0.1`, `DATABASE_SSL=true`, `TRUSTED_PROXY=127.0.0.1/32,::1/128`. MySQL cần TLS với certificate hợp lệ, khớp hostname; cấu hình CA tin cậy nếu dùng CA nội bộ, không tắt verify. Driver bật `rejectUnauthorized` và `verifyIdentity`; không nhận tham số query trong DATABASE_URL để tránh ghi đè bảo mật.
- Khi bật TLS, `DATABASE_URL` phải dùng DNS hostname khớp certificate (ví dụ `db.example.com`), không dùng IP literal IPv4/IPv6. Đây là giới hạn chủ động để tránh nhánh driver kiểm sai tên certificate với IP.
- Chỉ khi kết nối database localhost không TLS trong môi trường phát triển, driver cho phép lấy RSA key từ server để đăng nhập `caching_sha2_password`. Kết nối MySQL từ xa cần TLS, không bật cách này cho production.
- Ví dụ `deploy/Caddyfile` cho Caddy chạy cùng host. Đặt `QUIZAI_DOMAIN`, trỏ DNS và dùng TLS tự động của Caddy; không bật log URL request chứa thông tin người dùng. Chỉ mở public 80/443, không mở cổng backend/database.
- Chỉ trust địa chỉ proxy cụ thể, không dùng `true`, `0.0.0.0/0` hoặc `::/0`. Proxy phải ghi đè X-Forwarded-*; backend từ chối HTTP trong production. Chưa triển khai lên server thật trong bước này.
- Hàng ngày dọn `sessions` đã hết hạn tuyệt đối; FK tự xóa refresh hashes. Không xóa consumed refresh hashes của phiên còn hạn vì cần phát hiện replay. Dọn `auth_limits` hết cửa sổ và hết cooldown sau ít nhất 1 ngày để hạn chế tăng dữ liệu. Chạy maintenance bằng quyền phù hợp và theo transaction; không xóa counters còn hiệu lực.

## Giới hạn hiện tại

Chưa nối Android, chưa có reset mật khẩu/email verification, mã hóa Room, sinh trắc học hay Gemini proxy. Người dùng vẫn có thể tạo nhiều tài khoản; quota/budget AI toàn cục thuộc bước 6. Chưa đo tải và chưa kiểm thử TLS với hạ tầng production. Cần tránh credential thật trong file `.env.example`, test fixture và báo cáo.

Chuyển đổi ngày 01/12/2026 thay backend PostgreSQL bằng MySQL. Migration hiện tại khởi tạo database MySQL mới; không tự chuyển tài khoản/phiên đã có trên PostgreSQL, không xóa hoặc chỉnh sửa database PostgreSQL cũ.

Tham chiếu: [OWASP Password Storage](https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html), [MySQL2](https://sidorares.github.io/node-mysql2/docs), [MySQL DDL implicit commit](https://dev.mysql.com/doc/refman/8.4/en/implicit-commit.html), [Fastify logging](https://fastify.dev/docs/latest/Reference/Logging/).
