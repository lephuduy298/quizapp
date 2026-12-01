# Chuyển backend xác thực sang MySQL — 01/12/2026

Người dùng yêu cầu dùng MySQL thay PostgreSQL. Phạm vi: backend bước 1, cấu hình, migration, kiểm thử và kế hoạch cho các bước tiếp theo; không triển khai bước 2 Android.

## Các thay đổi

- Driver `mysql2/promise`, gỡ `pg`/`@types/pg`; giữ nguyên HTTP API và chính sách xác thực.
- MySQL 8.4 LTS/InnoDB, prepared statements với `?`, xử lý duplicate username qua unique constraint.
- `DATETIME(3)` và driver timezone UTC giữ chính xác ranh giới hết hạn token, kể cả máy phát triển chạy Asia/Saigon.
- `utf8mb4_0900_bin` giữ phân biệt dấu của username và khóa rate limit; ID/hash dùng ASCII binary.
- Mỗi transaction dùng READ COMMITTED, khóa dòng để kiểm tra bộ đếm/phiên; sau chờ refresh phải thấy token đã consumed.
- Named migration lock trên cùng connection; DDL MySQL tự commit, nên mỗi CREATE TABLE chạy lại được sau gián đoạn. Không khẳng định migration nhiều bảng là atomic.
- TLS production kiểm tra CA và hostname. Không chấp nhận URL query tùy ý; cho phép RSA public key retrieval không TLS chỉ với database localhost để phát triển.
- Rà soát độc lập xác nhận mysql2/Node có nhánh TLS dùng IP kiểm tên localhost thay vì IP đích. Chọn fail-closed: từ chối IP literal IPv4/IPv6 khi bật TLS, yêu cầu DNS khớp certificate; có test RED→GREEN. Giới hạn: hạ tầng database chỉ cung cấp IP phải bổ sung DNS trước khi bật TLS.
- Docker test riêng localhost:53306, database ngẫu nhiên; không dùng MySQL/root/data của dịch vụ khác.

## Giới hạn chuyển đổi

Migration khởi tạo schema MySQL mới. Không chạy chuyển dữ liệu tài khoản/phiên từ PostgreSQL và không xóa dữ liệu PostgreSQL. Nếu có dữ liệu backend thật cần giữ, phải bổ sung bước export/import riêng có kiểm chứng trước khi cutover.

## Kiểm chứng

- RED: test dùng cấu hình MySQL thất bại trước khi đổi implementation vì backend còn import driver `pg` đã gỡ.
- Sau chuyển đổi: 31 kiểm thử qua trên MySQL 8.4 thật, bao gồm 28 ca cũ và các ca tên có/không dấu, UTC millisecond boundary, migration gián đoạn.
- Kết quả cuối: `npm ci --no-fund` thành công, npm báo 0 vulnerabilities tại thời điểm cài; `npm test` **32/32 passed**, `npm run typecheck` và `npm run build` exit 0.
- Smoke test mã build qua HTTP localhost: health/register/login/refresh/me/logout/revocation qua trên database MySQL tạm riêng; tự đóng server và xóa database sau kiểm tra.
- Không chạy test Android vì không đổi mã/dependency Android. Chưa triển khai hay kiểm tra certificate trên hạ tầng production.
