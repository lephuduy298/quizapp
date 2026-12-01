# QuizAI Security Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Triển khai sáu nhóm bảo mật, giữ dữ liệu học tập local và xác thực tài khoản/API ở backend.

**Architecture:** Backend quản lý tài khoản, phiên và Gemini proxy. Android giữ Room mã hóa, định danh owner bằng ID backend, khóa local bằng sinh trắc học và kiểm tra dữ liệu ở các trust boundary.

**Tech Stack:** Android Kotlin/Compose/Room/Retrofit hiện có; AndroidX Biometric, SQLCipher; backend TypeScript/Fastify/MySQL 8.4 LTS theo lựa chọn người dùng ngày 01/12/2026.

**Spec:** `docs/superpowers/specs/2026-11-30-security-design.md` — đọc cùng kế hoạch này.

**Trạng thái:** Task 1 đã triển khai và kiểm chứng; ngày 01/12/2026 đã triển khai xác thực Android cần thiết của Task 2 và tách dữ liệu Task 3. Chi tiết tại `docs/security/step-1-progress.md` và `docs/security/account-isolation-progress.md`. Task 4–8 chưa thực hiện. Chưa deploy hoặc chuyển dữ liệu ứng dụng thật; kiểm chứng thiết bị thật của Task 2–3 còn chờ thiết bị.

## Global Constraints

- Giữ minSdk 24, Room 2.7.0 và kiến trúc Compose hiện tại; chỉ nâng dependency khi tương thích được kiểm chứng.
- ID chủ sở hữu do backend cấp, không dùng username làm khóa phân quyền mới.
- Một database SQLCipher, không đồng bộ đề/lịch sử lên server.
- Không destructive migration; không gán dữ liệu dùng chung cũ cho người đăng nhập đầu tiên.
- Không mật khẩu/token/API key trong log; không key Gemini trong APK.
- Khóa app mặc định sau 60 giây ở nền; token API 15 phút, phiên refresh tối đa 7 ngày.
- Mọi giá trị bảo mật khác thực hiện đúng spec; thay đổi phải cập nhật cả spec và test.

## Review Focus

- A đăng xuất/chuyển sang B trong khi AI, timer hoặc collector của A còn chạy: không đọc/ghi dữ liệu A dưới phiên B — Task 3/6.
- Crash, thiếu dung lượng hoặc mất điện khi chuyển database: có thể phục hồi, không tự xóa dữ liệu — Task 4.
- Hai request refresh/quota đồng thời hoặc retry sau timeout: không cấp lại phiên bị thu hồi hay gọi AI vượt hạn mức — Task 1/6.
- Sinh trắc học thay đổi, cold start từ widget và reminder chạy khi app khóa: không lộ nội dung, không làm mất database — Task 5.
- Ảnh giả MIME, ảnh quá nhiều pixel hoặc AI trả JSON hợp lệ nhưng đáp án ngoài mảng: từ chối trước lưu, không crash/OOM — Task 7.

## File Structure

Đường dẫn dưới đây tương đối với root repository `quizapp`; tên file mới là đề xuất, file hiện có đã được đọc.

- Backend mới tại `backend/`: `src/app.ts`, `src/config.ts`, `src/db.ts`, `src/auth/{routes,service,session}.ts`, `src/ai/{routes,service,quota,validation}.ts`, `migrations/001_auth.sql`, `migrations/002_ai_usage.sql`, `test/`, `openapi.yaml`, `package.json`, lockfile, `.env.example`, `compose.yaml`.
- Android mới trong `app/src/main/java/com/example/`: `security/{SessionManager,SecureTokenStore,DatabaseKeyManager,AppLockManager,BiometricUnlockManager}.kt`, `data/remote/{AuthApiService,ProxyApiService}.kt`, `data/repository/AuthRepository.kt`, `data/local/LegacyDataMigrator.kt`, `data/validation/{ImageInputValidator,GeneratedQuizValidator}.kt`, `ui/screens/{AppLockScreen,GeneratedQuizPreviewScreen}.kt`.
- Sửa `DependencyContainer.kt`, `MainActivity.kt`, `QuizApplication.kt`, UserManager, các entity/DAO/repository/ViewModel đang dùng account hoặc database; screens Auth/Camera/Home; widget/reminder; RetrofitClient/AIRepository; Gradle, Manifest và backup rules.
- Test logic/Room tại `app/src/test/java/com/example/security/`; test SQLCipher/Keystore/Biometric và migration file thật tại `app/src/androidTest/java/com/example/security/`; mở rộng test learning/review hiện có.

## Task 1: Backend đăng ký, đăng nhập và phiên

**Phụ thuộc:** không có. **Đầu ra:** API xác thực chạy được với database test.

**Files:** tạo backend bootstrap/config/db, auth routes/service/session, `001_auth.sql`, OpenAPI và `backend/test/auth.test.ts`.

**Interfaces:** `POST /auth/register {username,password}` tạo tài khoản; `/auth/login` trả `{user:{id,username},accessToken,accessExpiresAt,refreshToken,refreshExpiresAt}`; `/auth/refresh {refreshToken}` rotation trả cùng cấu trúc; `/auth/logout` thu hồi phiên theo refresh token/phiên đã xác thực, idempotent. `authenticate(request)` cung cấp principal `{userId,sessionId}`, không tin owner trong body. Token raw chỉ xuất hiện trong response qua HTTPS.

- [x] Viết test: hai tài khoản cùng mật khẩu có hash khác nhau; verify đúng/sai; Unicode và độ dài; lỗi login chung; lần sai thứ 5 gây cooldown, login đúng trong cooldown vẫn bị từ chối, hết hạn cho thử lại; trạng thái tồn tại qua restart.
- [x] Thêm test access hết hạn, logout, refresh reuse và hai refresh cạnh tranh; rotation/revocation nguyên tử, token raw không xuất hiện trong database/log.
- [x] Thiết lập `npm ci`, `npm test`, `npm run typecheck`, `npm run build` trong package.json và database test cô lập. Xác nhận test thiếu tính năng thất bại rồi triển khai tối thiểu để pass.
- [x] Dùng Argon2id và chính sách spec; đặt unique/index/migration, HTTPS deployment config và env mẫu không chứa bí mật. Rate limiting login bền qua restart; không tiết lộ tài khoản qua lỗi hoặc nhánh bỏ qua hash quá nhanh.
- [x] Chạy `npm test -- auth.test.ts`, toàn bộ test, `npm run typecheck`, `npm run build`; kiểm chứng hash, expiry, counters bằng integration test MySQL. Bản đầu 28 test PostgreSQL đã được thay bằng bộ test MySQL có thêm ca collation/UTC/phục hồi migration. Chi tiết tại `docs/security/mysql-transition.md`.

## Task 2: Android dùng phiên backend, ngừng lưu mật khẩu

**Phụ thuộc:** Task 1. **Đầu ra:** đăng ký/login/logout online, phục hồi phiên bằng refresh, UI hiển thị trạng thái mạng/lỗi đúng.

**Files:** tạo AuthApiService/AuthRepository/SessionManager/SecureTokenStore; sửa UserManager, AuthScreen, QuizViewModel, MainActivity, DependencyContainer, RetrofitClient; tạo `AuthRepositoryTest.kt`, `SessionManagerTest.kt` và instrumentation `SecureTokenStoreTest.kt`.

**Interfaces:** `SessionManager.state: StateFlow<SessionState>`; `requireUnlockedOwnerId(): String` chỉ trả ID nếu đang mở khóa; `generation: Long` đổi khi khóa/đăng xuất/chuyển tài khoản. `AuthRepository.login(username,password)` là suspend, trả kết quả có lỗi typed; UI không gọi synchronous Boolean login cũ. `SecureTokenStore` chỉ persist refresh token đã mã hóa; access token trong memory.

- [ ] Viết test login thành công/lỗi/offline, cold start, access expiry, single-flight refresh và logout lúc request đang chờ; xác nhận không tự chuyển sang account khác hoặc dùng `current_user` làm bằng chứng xác thực.
- [ ] Nối API, đổi caller sang suspend/state loading, tách nhắc học/streak khỏi thông tin xác thực trong UserManager. Dọn token trên logout; pending revocation offline giữ credential mã hóa riêng chỉ dùng để revoke, xóa khi server xác nhận/hết hạn. Test hàng đợi qua process restart và không thể dùng credential này để refresh account đã logout.
- [ ] Chỉ cho chuyển tài khoản sau khi hủy scope của phiên trước; chưa cho phép sử dụng dữ liệu legacy như dữ liệu riêng cho tới Task 3. Thêm Network Security Config: release chỉ HTTPS; debug local ngoại lệ có phạm vi nếu cần.
- [ ] Chạy `./gradlew.bat :app:testDebugUnitTest --tests '*security*'` và instrumentation token store; xác nhận token không nằm rõ trong SharedPreferences/log/backup. Commit riêng.

## Task 3: Owner, liên kết legacy và chặn truy cập chéo

**Phụ thuộc:** Task 2. **Đầu ra:** A/B có dữ liệu riêng trong mọi tính năng.

**Kế hoạch chi tiết:** `docs/superpowers/plans/2026-12-01-account-isolation.md`, thiết kế `docs/superpowers/specs/2026-12-01-account-isolation-design.md`. Mới lập kế hoạch, chưa triển khai bước 3.

**Files:** sửa Entities/Dao/LearningEntities/ReviewEntities/AppDatabase (schema v5, exportSchema), QuizRepository/LearningRepository/ReviewRepository, QuizViewModel/ReviewViewModel/AdaptivePracticeViewModel; thêm LegacyDataMigrator; cập nhật fixture/demo/test migration và tests mới `OwnershipTest.kt`, `LegacyAccountLinkTest.kt`.

**Interfaces:** mỗi repository nhận SessionManager qua constructor; thao tác dữ liệu lấy owner từ phiên, không nhận owner từ UI. DAO nhận owner rõ trong query. LegacyDataMigrator dùng `preview(localUsername,localPassword)` và `confirmImport(previewId)` theo kế hoạch chi tiết; owner đích lấy từ lease hiện tại, không nhận backendUserId tùy ý từ UI.

- [ ] Viết ma trận A/B cho list/get/update/delete folder, quiz, question, history; move vào folder của B; skill/classify, flashcard, note/favorite, start/resume/answer learning session và thống kê; gọi thẳng repository với ID của B cũng bị từ chối.
- [ ] Viết migration test 2/3/4→5: giữ tiến độ userKey, cách ly shared data, không gán theo username trùng; import có xác nhận, chạy lại không nhân đôi; thất bại không xóa mật khẩu local; không gửi credential legacy lên backend.
- [ ] Thêm owner/index, query có scope và transaction kiểm tra quan hệ theo spec. Cập nhật tất cả callers và demo data; không giữ API repository public không scope.
- [ ] Hủy collector/request/timer khi phiên đổi; kiểm tra generation trước commit; mọi ViewModel clear dữ liệu cũ. Viết test A bắt đầu request, logout, B login rồi response A về: không ghi dưới B.
- [ ] Chạy test ownership/migration và toàn bộ `:app:testDebugUnitTest`; kiểm tra thủ công A/B trên cùng máy. Commit riêng.

## Task 4: SQLCipher, Keystore và chuyển database an toàn

**Phụ thuộc:** Task 3. **Đầu ra:** dữ liệu mới/cũ dùng database mã hóa, mất khóa không gây xóa ngầm.

**Files:** DatabaseKeyManager, AppDatabase, DependencyContainer; Gradle/version catalog; Manifest, backup_rules/data_extraction_rules; instrumentation `EncryptedDatabaseTest.kt`, `DatabaseFileMigrationTest.kt`.

**Interfaces:** `DatabaseKeyManager.loadOrCreatePassphrase(): ByteArray` chỉ tạo khi chưa có database, báo lỗi typed nếu có database mà thiếu khóa; `AppDatabase` mở bằng passphrase qua SQLCipher factory. Luồng migrate có trạng thái durable và loại trừ truy cập đồng thời.

- [ ] Chọn artifact SQLCipher hiện hành tương thích Room, minSdk 24 và yêu cầu native 16 KiB page; pin phiên bản sau thử build, không dùng hướng dẫn legacy mặc định.
- [ ] Viết instrumentation: SQLite thường/sai key không đọc được, SQLCipher đúng key đọc được; chuyển file thật giữ counts/quan hệ/progress; crash giả lập từng bước và ENOSPC không mất dữ liệu.
- [ ] Thực hiện export file/WAL/validate/swap/recovery theo spec. Test cả DB v4 plaintext→v5 encrypted và cài mới; không coi Room migration là mã hóa file.
- [ ] Bọc passphrase bằng AES-GCM/Keystore, mỗi lần mã hóa có IV mới; giới hạn thời gian giữ bản plaintext trong memory; không ghi key/log. Đóng database và ngăn repository mở lại khi khóa app (hoàn thiện Task 5).
- [ ] Loại trừ dữ liệu/keys/auth khỏi backup cả cloud và device transfer. Test missing key/invalidation/restore lỗi: thông báo, giữ file cũ, chỉ reset khi xác nhận chủ động.
- [ ] Chạy `./gradlew.bat :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.package=com.example.security`; chạy lại unit tests và build debug. Commit riêng.

## Task 5: App lock, BiometricPrompt và đường vào nền

**Phụ thuộc:** Task 2–4. **Đầu ra:** khóa ứng dụng thực sự bao phủ Activity, widget/reminder và process restart.

**Files:** AppLockManager/BiometricUnlockManager/AppLockScreen; MainActivity/QuizApplication/DependencyContainer; Manifest/Gradle; toàn bộ widget/reminder đang đọc database; `AppLockManagerTest.kt`, instrumentation `AppLockEntryPointTest.kt`.

**Interfaces:** `AppLockManager.onBackground()/onForeground()` dùng clock có thể fake; `lock()` hủy scope, đổi generation, chặn truy cập data và đóng DB an toàn. `BiometricUnlockManager` tạo/giải mã grant bằng CryptoObject, ràng buộc owner đã xác thực; không mở phiên API mới.

- [ ] Viết test trước/sau mốc 60 giây, process death, rotation, cold start, widget/deep link, hết hạn API token khi offline và logout offline. Grant offline không tồn tại sau logout hoặc tự chuyển sang B.
- [ ] Nối BiometricPrompt strong/CryptoObject, chỉ bật sau online login; handling cancel/error/khóa sensor, không cảm biến, chỉ có biometric yếu, enrollment thay đổi. Fallback online password không xóa database.
- [ ] Khóa repository và database ngoài UI; tránh khởi tạo DB sớm trong Application/reminder. Khi đang khóa, widget/reminder chỉ hiện nội dung chung; sau unlock cập nhật đúng owner; không giữ snapshot riêng từ phiên trước. Che recent-app preview/FLAG_SECURE.
- [ ] Unit test clock/session; instrumentation/mock UI prompt; kiểm tra prompt thật và khóa Keystore trên thiết bị vật lý có biometric strong, thêm thiết bị/emulator API 24 và API 30+. Ghi rõ phần nào chưa có phần cứng kiểm tra.
- [ ] Chạy regression learning/review/widget và `:app:lintDebug`; commit riêng.

## Task 6: Gemini proxy, quota và loại key khỏi APK

**Phụ thuộc:** Task 1–3; dùng app lock generation từ Task 5 trước nghiệm thu toàn luồng.

**Files:** backend AI routes/service/quota/validation, `002_ai_usage.sql`, `backend/test/ai-proxy.test.ts`, `backend/test/validation.test.ts`; ProxyApiService, AIRepository, RetrofitClient, DependencyContainer, QuizViewModel; build config/secrets/README; `ProxyAIRepositoryTest.kt`.

**Interfaces:** giữ interface AIRepository hiện tại cho ba thao tác nhưng implementation đổi thành proxy. Auth principal cấp owner; request tạo đề có idempotency key; response schema chuẩn hóa theo GeminiQuizResponse, lỗi có `{code,message,requestId,retryAfterSeconds?}`. OpenAPI quy định rõ 401/409/413/415/422/429/502/504.

- [ ] Dùng Gemini fake viết integration tests: thiếu/hết hạn/thu hồi token bị từ chối; 5 requests/phút, 30 upstream/ngày và budget chung 300/ngày; ranh giới UTC, hai request tranh slot cuối; login account B không dùng quota A.
- [ ] Viết test idempotency: retry cùng key không gọi upstream hai lần; khác owner không đọc kết quả nhau; khác body bị conflict. Pending trả 202; đã xử lý trả 409 `RESULT_ALREADY_PROCESSED`; crash sau gửi upstream trả 409 `UPSTREAM_OUTCOME_UNKNOWN`. Không persist nội dung AI, không tự gửi lại; metadata đến hết phiên server theo spec. Giới hạn concurrency/timeouts và chi phí của retry phải được tính.
- [ ] Viết backend validation tests và triển khai `ai/validation.ts` với toàn bộ giới hạn ảnh, prompt, JSON và explanation trong spec ngay ở task này; lỗi không gọi upstream hoặc không trả dữ liệu không hợp lệ. Task 7 dùng lại contract này để kiểm tra phía Android.
- [ ] Triển khai proxy một dịch vụ, giữ key chỉ ở backend runtime, fixed upstream/model và max output token. AI service gọi validator trước trả kết quả. Triển khai quota MySQL nguyên tử; chưa cần Redis.
- [ ] Android dùng access token, handling refresh/Retry-After/cancel; giữ tương thích ba chức năng AI, không tự retry quota bằng logic cũ. Kiểm tra phiên/generation trước ghi dữ liệu.
- [ ] Xóa DirectGeminiAIRepositoryImpl và GEMINI_API_KEY khỏi client build; tắt BODY logging, bỏ log raw JSON và sanitize lỗi. Kiểm tra artifact APK với key giả chuyên dụng để chứng minh key không nhúng; không in key thật khi tìm kiếm.
- [ ] Chạy `npm test -- ai-proxy.test.ts`, unit test Android, mock end-to-end rồi smoke test Gemini thật với ít request. Cutover xong mới đổi/thu hồi key đã từng phát hành; không thực hiện thao tác tài khoản nhà cung cấp trong tác vụ lập kế hoạch. Commit riêng.

## Task 7: Validation ảnh/AI và xem trước trước khi lưu

**Phụ thuộc:** Task 3 và contract validation backend ở Task 6. **Đầu ra:** request bị giới hạn tài nguyên, kết quả không hợp lệ không lọt database.

**Files:** ImageInputValidator/GeneratedQuizValidator, CameraScanScreen/QuizViewModel/GeminiQuizResponse, GeneratedQuizPreviewScreen; backend ai/validation/routes/service; `ImageInputValidatorTest.kt`, `GeneratedQuizValidatorTest.kt`, `QuizPreviewSaveTest.kt`, backend `validation.test.ts`.

**Interfaces:** `ImageInputValidator.prepare(uri): Result<ValidatedImage>` là suspend, kiểm tra stream/metadata trước bitmap, kết quả multipart JPEG/PNG đã giới hạn; `GeneratedQuizValidator.validate(quiz): List<ValidationError>` dùng cùng ràng buộc spec. ViewModel có trạng thái Preview, chỉ `confirmSave()` mới ghi database, kiểm tra lại owner/generation và dữ liệu cuối cùng.

- [ ] Viết test ảnh trống/hỏng/giả MIME, >5 MiB, >12 MP, stream không có kích thước công bố; camera/thư viện dùng cùng kiểm tra; giới hạn trước decode không gây OOM.
- [ ] Viết test JSON lỗi/response >1 MiB, 0/51 câu, title/question/options quá dài, lựa chọn rỗng/trùng, index âm/ngoài mảng/không nguyên; đáp án hợp lệ 2–4 options; explanation >8.000 ký tự bị từ chối.
- [ ] Áp dụng validation hai phía; backend request cap 6 MiB trước parse, giới hạn decode và thời gian; client không dựa riêng MIME/extension. Nội dung ảnh/prompt chỉ là dữ liệu, không điều khiển quyền hoặc công cụ.
- [ ] UI xem/sửa/xác nhận, cảnh báo đáp án AI có thể sai; cancel không lưu; xác nhận hai lần không tạo hai đề; lưu thêm vào đề cũ cũng cần owner và transaction. Luồng thủ công dùng cùng validator.
- [ ] Chạy backend validation tests và Android validator/UI tests; kiểm tra lỗi không lưu nửa đề hoặc lộ raw response. Commit riêng.

## Task 8: Kiểm thử tổng hợp và hồ sơ báo cáo

**Phụ thuộc:** tất cả. **Đầu ra:** build có thể demo, bộ bằng chứng kiểm thử và danh sách giới hạn đã xác minh.

**Files:** `docs/security/verification.md`, cập nhật README và `.env.example` chỉ cấu hình backend URL cho Android; backend deploy/env guide và test fixtures không chứa dữ liệu thật.

- [ ] Chạy backend `npm ci`, `npm test`, `npm run typecheck`, `npm run build`; Android `./gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug`; instrumentation security và regression cần thiết. Release build khi có signing config phù hợp; không coi thiếu key ký release là kết quả test pass.
- [ ] Demo A/B: tạo/sửa/xóa/move/import, lịch sử, flashcard/sổ sai/kỹ năng, logout khi AI chờ; offline/online, app restart, background, widget và thông báo.
- [ ] Kiểm tra file DB, preferences, logcat, APK và backup rules bằng dữ liệu/key thử. Không đưa credential thật vào ảnh chụp/báo cáo.
- [ ] Tạo bảng bằng chứng: mã test, rủi ro, bước thực hiện, kết quả mong đợi/thực tế, ảnh/log đã che thông tin, thiết bị/API đã kiểm tra và giới hạn còn lại.
- [ ] Kiểm tra diff cuối, chỉ commit file đúng phạm vi. README hiện có thay đổi và `outputs/` là nội dung có sẵn trước tác vụ: không sửa/xóa/commit nhầm.

## Tiến độ dự kiến

Ước lượng cho một người đã quen Android và backend, chưa gồm chờ hạ tầng/thiết bị; đây là ngân sách lập kế hoạch, không cam kết thời hạn.

| Mốc | Công việc | Ngày công |
|---|---|---:|
| 1 | Backend auth + Android session (Task 1–2) | 4–6 |
| 2 | Ownership + legacy migration (Task 3) | 3–4 |
| 3 | SQLCipher + biometric/app lock (Task 4–5) | 4–6 |
| 4 | Proxy + validation/preview (Task 6–7) | 4–5 |
| 5 | Regression, sửa tích hợp, bằng chứng báo cáo (Task 8) | 2–3 |
| | **Tổng** | **17–24** |

Task 6 có thể bắt đầu sau Task 3 và đi cùng Task 7; không bắt buộc làm mã hóa trước proxy. Ưu tiên hoàn thành từng mốc có thể demo, không ghép mọi thay đổi thành một lần migration lớn.
