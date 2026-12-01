# Thiết kế bảo mật QuizAI

Ngày: 30/11/2026. Trạng thái: đề xuất để duyệt trước khi viết mã.

## Mục tiêu và phạm vi

Triển khai đủ sáu nhóm: xác thực, khóa ứng dụng bằng sinh trắc học, mã hóa Room, phân quyền dữ liệu, proxy Gemini và kiểm tra ảnh/phản hồi AI. Mục đích là đồ án có tính năng hoạt động và có ca kiểm thử chứng minh từng biện pháp.

Người dùng đã chọn: **tài khoản ở backend, dữ liệu học tập ở máy**. Các giá trị chính sách và công nghệ backend dưới đây là đề xuất của người lập kế hoạch, chưa phải lựa chọn do người dùng xác nhận.

Không bổ sung đồng bộ dữ liệu học tập lên cloud, vai trò giảng viên/admin hay hệ thống tổ chức thi chính thức. Không tuyên bố chống được thiết bị root, mã độc đã chiếm tiến trình hay bảo đảm đáp án AI đúng kiến thức.

## Hiện trạng đã đọc trong mã nguồn

- `app/src/main/java/com/example/data/local/UserManager.kt`: lưu mật khẩu rõ trong `user_auth_prefs`; trạng thái đăng nhập là `current_user`, chưa có phiên backend.
- `data/local/AppDatabase.kt`: Room version 4, một database chung, chưa có SQLCipher; migration 2→3 và 3→4 đã tồn tại.
- `data/local/Entities.kt`, `Dao.kt`, `data/repository/QuizRepository.kt`: đề, thư mục và lịch sử làm bài chưa có chủ sở hữu; đọc/sửa/xóa chủ yếu theo ID.
- `data/local/LearningEntities.kt`, `ReviewEntities.kt`: một phần tiến độ đã dùng `userKey` theo tên tài khoản. Ngân hàng câu hỏi và phân loại kỹ năng vẫn cần kiểm tra quyền.
- `data/repository/AIRepository.kt`: gọi Gemini trực tiếp qua `BuildConfig.GEMINI_API_KEY`, có retry và log nội dung phản hồi.
- `data/remote/RetrofitClient.kt`: `HttpLoggingInterceptor.Level.BODY` chưa tách theo build.
- `ui/QuizViewModel.kt`: kết quả AI được lưu ngay; chưa có bước xem trước và xác nhận.
- `ui/screens/CameraScanScreen.kt`: giải mã ảnh thư viện trực tiếp, cần kiểm tra trước khi cấp phát bitmap lớn.
- Manifest đang bật backup; các file backup rules còn là mẫu. Widget và reminder truy cập database ngoài Activity.
- Có JUnit/Robolectric, kiểm thử migration, learning/review và Android instrumentation để mở rộng.

## Các hướng đã cân nhắc

1. Giữ tài khoản local và chỉ thêm proxy: ít sửa đăng nhập nhưng cần cơ chế định danh server riêng; tài khoản tự tạo trên máy không chứng minh được danh tính cho quota. Không chọn.
2. **Tài khoản backend, dữ liệu học tập local:** người dùng đã chọn; hỗ trợ học offline và xác thực API đáng tin cậy, cần chuyển tài khoản cũ và thêm backend.
3. Đưa cả dữ liệu học tập lên backend: thuận lợi cho đồng bộ và phân quyền server toàn bộ, nhưng mở rộng phạm vi không cần thiết cho yêu cầu hiện tại.

## Kiến trúc đề xuất

- Android giữ Kotlin, Compose, Room và Retrofit hiện có; thêm AndroidX Biometric và SQLCipher tương thích Room 2.7.0/minSdk 24.
- Backend: Node.js LTS + TypeScript + Fastify + **MySQL 8.4 LTS**, một dịch vụ triển khai. Người dùng chọn MySQL thay PostgreSQL ngày 01/12/2026. Chưa cần Redis/microservice. Dùng InnoDB, READ COMMITTED cho transaction xác thực, UTF-8 và collation phân biệt dấu, ngày giờ UTC.
- Backend chỉ lưu tài khoản, phiên, bộ đếm hạn mức; ảnh/prompt chỉ được xử lý tạm để gọi Gemini. Không lưu đề và lịch sử học trên backend.
- Một database Room mã hóa dùng chung trong sandbox; mọi dữ liệu riêng có `ownerId` là ID bất biến do backend cấp. Repository lấy ID từ phiên hiện tại, không nhận danh tính tùy ý từ UI.
- Không có API `/quizzes` trong phạm vi này. Kiểm thử truy cập chéo đề diễn ra ở repository/DAO Android; API kiểm thử quyền sở hữu phiên và quota.
- Đăng nhập đầu tiên, đăng nhập lại sau logout và gọi AI cần mạng. Sau một lần đăng nhập online thành công, tài khoản được phép mở lại dữ liệu local bằng cơ chế mở khóa đã thiết lập trên thiết bị, kể cả khi access token hết hạn. Quyền offline này không cho phép gọi API khi phiên server hết hạn/thu hồi; thu hồi server không có hiệu lực tức thì khi thiết bị mất mạng.

## Chính sách xác thực đề xuất

- Backend dùng Argon2id qua thư viện, salt ngẫu nhiên riêng; thông số khởi điểm 19 MiB, 2 iterations, parallelism 1 và đo lại trên môi trường chạy. Mật khẩu 15–128 ký tự, chấp nhận Unicode/khoảng trắng, không trim hay cắt mật khẩu.
- Chuẩn hóa username bằng trim/lowercase với quy tắc nhất quán, unique tại database; tên hiển thị riêng. Thông báo đăng nhập thất bại không tiết lộ tài khoản tồn tại.
- Sau 5 lần sai trong 15 phút, tạm chặn đăng nhập tài khoản đó 15 phút; có hạn chế bổ sung theo IP. Không khóa tài khoản vĩnh viễn, không tự thu hồi phiên hợp lệ chỉ vì có người đoán sai mật khẩu. Bộ đếm tồn tại qua restart backend.
- Access token ngẫu nhiên 256 bit, hạn 15 phút; refresh token ngẫu nhiên 256 bit, hạn tuyệt đối 7 ngày. Server chỉ lưu hash token; access token xác thực qua bảng phiên và trạng thái thu hồi. Refresh rotation nguyên tử, phát hiện reuse thu hồi cả phiên, không gia hạn quá hạn tuyệt đối.
- Android giữ access token trong bộ nhớ, refresh token mã hóa bằng khóa Keystore; không lưu lại mật khẩu. Refresh được gộp thành một tác vụ để tránh hai request dùng cùng refresh token.
- Logout online thu hồi phiên, xóa token/local unlock grant, hủy tác vụ và đóng dữ liệu trên máy; dữ liệu mã hóa giữ lại để lần sau đăng nhập đúng ID có thể dùng. Logout offline khóa local ngay và đưa yêu cầu thu hồi vào hàng đợi: giữ một bản refresh credential được mã hóa ở kho riêng chỉ phục vụ `/auth/logout`, tuyệt đối không dùng để refresh/đăng nhập; xóa khi thu hồi thành công hoặc phiên hết hạn. Giải thích giới hạn hiệu lực phía server đến khi có mạng.

## Phân quyền và chuyển dữ liệu

- Thêm `ownerId` cho folder, quiz, quiz_session và skill; các bảng tiến độ chuyển `userKey` sang ID backend. Câu hỏi kế thừa chủ sở hữu qua quiz. Mọi query quan sát, tra cứu và mutation đều có phạm vi tài khoản.
- Kiểm tra cả đối tượng nguồn và đích khi di chuyển đề; kiểm tra liên kết question→quiz, quiz→folder, question→skill và attempt→session. Mutation theo ID kèm owner được thực hiện trong transaction; tránh kiểm tra một đối tượng rồi cập nhật ID khác.
- Chuyển tài khoản phải hủy collector, timer, request AI và phiên luyện cũ; dùng session generation để chặn kết quả bất đồng bộ của A ghi vào B. Khóa app cũng chặn ghi kết quả trả muộn cho tới khi có phiên thích hợp.
- Dữ liệu cũ không có owner được cách ly, không tự gán cho tài khoản đăng nhập đầu tiên. Chỉ import bằng luồng người dùng xác nhận rõ rằng đó là dữ liệu dùng chung cũ; không tuyên bố xác minh được chủ sở hữu lịch sử.
- Liên kết tiến độ local cũ: xác thực tài khoản cục bộ cũ trên thiết bị và đăng nhập backend mới, xác nhận chuyển dữ liệu có `userKey` tương ứng; tên giống nhau không đủ làm bằng chứng. Không gửi hàng loạt mật khẩu local lên server. Tạo tài khoản backend mới yêu cầu người dùng nhập mật khẩu mới.
- Chỉ xóa bản ghi mật khẩu rõ của tài khoản đã chuyển sau khi việc liên kết được commit thành công; ngừng dùng hoàn toàn cơ chế login cũ sau chuyển đổi. Các tài khoản chưa chuyển được cô lập trong chế độ migration, không được coi là phiên ứng dụng hợp lệ.
- Kỹ năng dùng chung cũ được sao chép theo owner khi import để sửa phân loại của A không ảnh hưởng B. Giữ ID/ánh xạ cần thiết cho lịch ôn và lịch sử.

## SQLCipher và quản lý khóa

- Sinh khóa database ngẫu nhiên 32 byte bằng SecureRandom. Khóa AES-256-GCM không xuất được trong Android Keystore bọc khóa database; lưu ciphertext và IV trong vùng private/no-backup. Không lấy khóa từ username, mật khẩu hay hằng số trong APK.
- Khóa mã hóa database độc lập với khóa xác thực sinh trắc học: mục này bảo vệ file lưu trên máy; nó không tự thay thế kiểm tra owner hay khóa giao diện.
- Chuyển SQLite plaintext sang SQLCipher là bước chuyển file riêng, không chỉ tăng version Room: chặn truy cập, đóng connection, xử lý WAL, xuất sang file tạm mã hóa, kiểm tra integrity/foreign key/counts, đổi file có trạng thái phục hồi khi crash. Chỉ loại bỏ bản plaintext sau khi file mới được xác minh; không dùng destructive migration.
- Schema version 5 bổ sung owner và dữ liệu cách ly; kiểm thử các đường 2→3→4→5, 3→4→5, 4→5 và cài mới. Bật export schema cho migration test.
- Loại trừ database, mật khẩu cũ, token và wrapped keys khỏi cloud backup/device transfer bằng rules cho cả trước và từ Android 12. Database phụ thuộc khóa thiết bị, không phục hồi sang thiết bị khác bằng backup thông thường.
- Mất/hỏng khóa hoặc restore thiếu Keystore: báo không thể mở dữ liệu và chỉ xóa/tạo lại khi người dùng chủ động xác nhận. Không tự ghi đè database cũ. Không hứa khôi phục dữ liệu nếu chưa có chức năng export an toàn.

## Khóa app và sinh trắc học

- Session có trạng thái `SignedOut`, `Locked`, `Unlocked`; các trạng thái lỗi/chuyển tài khoản không cho truy cập repository.
- Mặc định khóa khi vào nền 60 giây; kiểm tra lại ở foreground, cold start, widget/deep link và process recreation. Đây là khóa local, khác với thời hạn token backend.
- Dùng AndroidX BiometricPrompt với `BIOMETRIC_STRONG` và CryptoObject để giải mã một bí mật mở khóa local, ràng buộc với owner đã đăng nhập trên thiết bị; không chỉ kiểm tra callback thành công. Fallback là đăng nhập backend bằng mật khẩu khi có mạng; sau đó có thể thiết lập lại biometric grant.
- Chỉ có sinh trắc học yếu hoặc không có cảm biến: không bật biometric grant; đăng nhập online để mở lại. Không tự thêm PIN ứng dụng. Thiết kế UI thông báo rõ giới hạn offline trên thiết bị này.
- Grant gắn tài khoản đã đăng nhập, không dùng sinh trắc học thiết bị để tự chọn/đăng nhập tài khoản khác. Mọi sinh trắc học được đăng ký trên thiết bị có thể mở tài khoản đã bật tính năng; đây không phải nhận dạng từng người trong thiết bị dùng chung.
- Khi thay đổi đăng ký sinh trắc học khiến khóa grant bị vô hiệu hóa: yêu cầu đăng nhập backend, không xóa database. Android minSdk 24 phải được kiểm tra với khả năng CryptoObject thực tế của từng API/device, không bật cấu hình fallback không tương thích.
- Khi khóa: xóa nội dung riêng khỏi UI/cache, hủy request và đóng database sau khi hoàn tất transaction đang commit. Reminder chỉ nhắc nội dung chung, widget không hiện dữ liệu học riêng và không mở database khi khóa; sau unlock mới cập nhật. Dùng FLAG_SECURE cho màn hình nhạy cảm, kiểm tra recent-app preview.

## Proxy và kiểm tra AI

- API dự kiến: `POST /auth/register`, `/auth/login`, `/auth/refresh`, `/auth/logout`; `POST /ai/quizzes/text`, `/ai/quizzes/image`, `/ai/explanations`. Định nghĩa OpenAPI trước khi nối Android.
- AI chỉ chấp nhận phiên server còn hiệu lực; owner lấy từ token. Không nhận Gemini API key, URL upstream hay model tùy ý từ client. HTTPS ở môi trường triển khai; cleartext chỉ được phép bằng cấu hình debug cho local dev nếu cần.
- Rate limit đề xuất 5 AI requests/phút/tài khoản, 2 request đồng thời/tài khoản; quota 30 lần gọi upstream/ngày UTC/tài khoản; thêm ngân sách chung 300 lần/ngày và giới hạn output token cấu hình trên server. Hạn mức dùng chung cho tạo đề và giải thích, lưu MySQL; reserve quota nguyên tử trước mỗi lần gọi upstream, kể cả retry có tính chi phí.
- `Idempotency-Key` gắn owner + endpoint + hash body; lưu metadata request state để retry cùng nội dung không phát sinh hai lần gọi, không persist ảnh/prompt/kết quả AI. Request đầu thành công nhận kết quả trực tiếp; retry khi đã hoàn tất trả 409 `RESULT_ALREADY_PROCESSED`, Android báo kết quả không thể phát lại và chỉ tạo request mới khi người dùng chủ động yêu cầu. Cùng key khác payload trả 409 conflict; request đang xử lý trả 202 pending. Nếu process chết sau khi gửi upstream, đánh dấu kết quả không xác định, trả 409 `UPSTREAM_OUTCOME_UNKNOWN`, không tự gọi lại với cùng key. Metadata giữ đến hết phiên server đã tạo request; key cũ không dùng được qua phiên mới. Backend không retry mù khi 429/quota; trả Retry-After phù hợp. Android bỏ chính sách retry hiện tại trên lỗi quota.
- API key chỉ ở biến môi trường/secret runtime backend; loại khỏi BuildConfig và log. Nếu key cũ đã phát hành, lên bước đổi/thu hồi key khi cutover, do người dùng kiểm soát tài khoản nhà cung cấp thực hiện.
- Ảnh: JPEG/PNG; tối đa 5 MiB dữ liệu ảnh, tối đa 12 triệu pixel khi decode, cạnh sau resize tối đa 2048 px. Kiểm tra byte thực, header/kích thước trước decode, giới hạn stream kể cả thiếu Content-Length, decode có giới hạn tài nguyên, re-encode bỏ metadata. Client dùng multipart để tránh nở Base64; server giới hạn toàn bộ request 6 MiB trước parse, thời gian xử lý và concurrency. Camera và thư viện dùng chung pipeline.
- Text prompt tối đa 4.000 ký tự; một kết quả 1–50 câu; title/topic tối đa 200 ký tự, câu hỏi tối đa 4.000 ký tự, 2–4 options không rỗng và không trùng sau trim, mỗi option tối đa 1.000 ký tự, correctOptionIndex là số nguyên thuộc mảng. Explanation tối đa 8.000 ký tự; raw response tối đa 1 MiB, giới hạn đọc stream trước parse. Quy tắc dùng chung cho tạo đề mới và thêm câu vào đề cũ.
- Backend kiểm tra JSON schema và các ràng buộc trên trước khi trả về; Android kiểm tra lại trước khi hiển thị/lưu. Khi một câu không hợp lệ, từ chối toàn bộ kết quả, không lưu nửa đề. Áp dụng cùng quy tắc nội dung cho chỉnh sửa/tạo thủ công.
- Kết quả hợp lệ hiển thị xem trước, sửa/xác nhận mới lưu trong transaction. AI không được chạy lệnh, chọn owner hay gọi công cụ; không đưa token/secrets vào prompt. Đây là giới hạn tác động của prompt injection, không cam kết loại bỏ hoàn toàn hoặc bảo đảm tính đúng của đáp án.
- Ảnh/prompt được gửi cho backend và Gemini; thông báo rõ cho người dùng. Không log password, token, ảnh, prompt hay toàn bộ AI response; chỉ log requestId, mã lỗi, độ trễ và quota.

## Nghiệm thu và thứ tự

Thực hiện theo kế hoạch đi kèm. Mỗi phần phải có test phủ hành vi bị từ chối và đường hợp lệ; chạy regression learning/review/widget. Tài liệu báo cáo trình bày rủi ro → biện pháp → kiểm thử → kết quả và giới hạn bảo vệ, không khẳng định đã an toàn chỉ vì thêm thư viện.

## Tài liệu tham chiếu

- OWASP Password Storage: https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html
- OWASP Authentication: https://cheatsheetseries.owasp.org/cheatsheets/Authentication_Cheat_Sheet.html
- Android Biometric: https://developer.android.com/identity/sign-in/biometric-auth
- SQLCipher Android: https://github.com/sqlcipher/sqlcipher-android
- Gemini key guidance: https://discuss.ai.google.dev/t/securing-your-gemini-api-key-is-crucial/106912
