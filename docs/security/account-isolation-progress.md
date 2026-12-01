# Tiến độ triển khai tách tài khoản — 01/12/2026

Plan: `docs/superpowers/plans/2026-12-01-account-isolation.md`.

- Người dùng đã yêu cầu thực hiện kế hoạch.
- Ruling: bước 2 chưa có; triển khai phần đăng nhập backend/phiên/token cần thiết trước khi tích hợp phân quyền. Không tạo ID local hoặc dùng username thay UUID. Không triển khai SQLCipher, biometric hoặc proxy Gemini trong lượt này.
- Ruling: tiếp tục checkout/nhánh update/atbm hiện có, bảo toàn các tài liệu kế hoạch chưa commit. Chỉ commit file thuộc phạm vi yêu cầu.
- Preflight: repository write và SessionManager transition dùng gate chung; ReviewRepository helper nội bộ tránh lấy mutex hai lần.
- Môi trường: đã cài SDK Android 36.1/build-tools 36.0.0 và Gradle cache trong `D:\dev\quizzapp\.tools`; Java 21. Không đưa công cụ hoặc debug keystore vào Git.

## Trạng thái

- [x] Phiên backend và owner gate
- [x] Room v5/migration
- [x] Repository quiz/review/learning
- [x] UI và callback cũ
- [x] Import legacy có phục hồi
- [x] Settings/widget/reminder
- [x] Rà soát mã và kiểm thử JVM/Robolectric
- [ ] Chạy nghiệm thu trên điện thoại/emulator (chưa có thiết bị kết nối)

## Kết quả và quyết định triển khai

Android dùng `/auth/register`, `/auth/login`, `/auth/refresh`, `/auth/logout` của backend hiện có. Chủ sở hữu là UUID backend, không dùng username hay preference `current_user`. Access token giữ trong bộ nhớ; refresh token/profile lưu AES-GCM bằng Android Keystore và bị loại khỏi backup. Phiên offline chỉ phục hồi tài khoản có refresh token còn hạn, không tự cấp access token API. Backend/MySQL và dữ liệu học tập trên máy không thay đổi vị trí lưu.

SessionManager dùng một mutex để tuần tự hóa chuyển phiên và transaction dữ liệu. Lease gắn ownerId/generation được giữ từ lúc bắt đầu thao tác; callback AI, timer, permission hoặc ViewModel cũ không được dùng phiên mới để ghi. ViewModelStore riêng được hủy mỗi lần đổi phiên. Flow phát trạng thái rỗng khi chuyển owner; repository kiểm tra ID và quan hệ đích bên trong transaction, kể cả batch.

Room v5 cách ly dữ liệu cũ bằng `legacy:shared` và `legacy:user:<key>`, giữ IDs/sequence/snapshot, xuất schema JSON, giữ đường migration 2→3→4→5. Câu hỏi kế thừa owner qua quiz; folder/quiz/history dùng quan hệ owner phù hợp. Không destructive migration.

Import yêu cầu đăng nhập backend và xác minh mật khẩu local cũ, xem trước rồi xác nhận. Toàn bộ ngân hàng chung được clone thành bản riêng (preview nói rõ phạm vi); chỉ evidence riêng của local user đã xác minh được clone. Nguồn giữ nguyên; lịch sử thi chung chưa biết chủ vẫn cách ly. Mapping và link PENDING_SETTINGS/COMPLETE giúp retry không nhân bản. Settings đích không bị ghi đè; xóa credential cũ sau khi Room và settings đích đã commit. Khôi phục pending chỉ dành cho owner đích.

Cài đặt mới dùng file `account_settings_v1`, tách hoàn toàn khỏi `user_auth_prefs` cũ để tránh username legacy trùng UUID backend. UI, widget và lịch nhắc theo dõi cả thay đổi phiên lẫn settings, bao gồm settings vừa import. Chỉ hủy notification khi đổi phiên, tránh xóa nhắc ôn hợp lệ sau mỗi chỉnh sửa cài đặt.

Rà soát mã đã phát hiện logout có thể bị hủy khi private ViewModelStore bị đóng. Phần xóa credential/ghi hàng đợi thu hồi và signOut hiện chạy trong NonCancellable dưới cùng auth mutex; gọi API thu hồi thực hiện sau đó. Refresh API không đổi generation nên không vô hiệu hóa màn hình hiện tại. Lỗi khôi phục lúc khởi động chỉ được đăng xuất generation ban đầu, không ảnh hưởng phiên đăng nhập mới.

Kiểm thử chạy chung còn phát hiện refresh settings đã chờ owner gate có thể ném lỗi sau khi owner đổi. Observer hiện xử lý DataAccessException như một tác vụ hết phiên, vẫn truyền cancellation; regression dùng barrier để đặt transition trước refresh trong hàng đợi mutex. Test ViewModel settings dùng Application tối thiểu để tách khỏi restore/background thật; test app/reminder riêng vẫn dùng QuizApplication.

Các lớp nhỏ OwnerLease/DataAccessException và DAO legacy được đặt cùng file liên quan để giảm số file. Dùng một lỗi truy cập chung nhằm không tiết lộ sự tồn tại của ID tài khoản khác. Thay đổi schema/repository/auth/UI được giao cùng một commit tích hợp thay vì phát hành migration riêng. Các đầu việc test của kế hoạch được gom theo hành vi, không tạo mọi tên file test dự kiến.

## Bằng chứng kiểm chứng

| Rủi ro | Kiểm thử thực tế |
|---|---|
| UUID giả bằng username, signed-out, lease A→B→A, thứ tự commit/transition, restore lỗi đè login mới | OwnerAccessTest |
| ID chéo, folder đích của B, batch, xóa folder | QuizOwnershipTest |
| Shared legacy vô hình, schema/FK/sequence, đường migration cũ | OwnershipMigrationTest, LearningMigrationTest, ReviewMigrationTest |
| Chứng minh nguồn, remap, evidence riêng, rollback, pending recovery, nhập lặp | LegacyImportTest |
| Skills/demo/session/attempt/note/event giữa A/B | LearningOwnershipTest |
| AI không tuân thủ cancellation quay về sau A→B→A | AccountSwitchIsolationTest |
| Token không lưu mật khẩu/access token; offline revocation; single-flight refresh; blob mất khóa; logout bị hủy | AuthRepositoryTest |
| Import cập nhật UI/alarm; ViewModel cũ không đổi settings B; username cũ trùng UUID | AccountSettingsTest, LegacySettingsCollisionTest, ReviewReminderSettingsTest |
| Regression luyện tập/flashcard/widget/navigation/reminder | Toàn bộ suite learning hiện có |

Lượt lint đầu báo 13 lỗi: ba domain debug thiếu thuộc tính và mười chỗ widget gọi API màu Glance restricted. Đã thêm `includeSubdomains=false` và đổi sang API màu day/night công khai, giữ màu resource sáng/tối.

Lượt cuối ngày 01/12/2026: `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:compileDebugAndroidTestKotlin` — **BUILD SUCCESSFUL**, 77 tests, 0 failures, 0 errors, 0 skipped. Lint 0 errors/88 warnings (còn cảnh báo deprecation, locale, layout/resource và các cảnh báo khác trong báo cáo). `git diff --check` đạt. APK: `app/build/outputs/apk/debug/app-debug.apk`. Log công cụ tại `D:\dev\quizzapp\.tools\verify-account-complete.log`, báo cáo test/lint tại `app/build/reports/` (không đưa build output vào Git).

## Giới hạn còn lại

- `adb devices` không có thiết bị: chưa chạy instrumentation, demo A/B hoặc migration trên điện thoại thật. `OwnershipDatabaseTest` kiểm tra owner qua đóng/mở Room và từ chối account khác; `StudyWidgetLiveStateTest` dùng fixture principal backend, cần chạy trên thiết bị.
- Migration được chạy trên fixture SQLite/Robolectric, chưa trên dữ liệu người dùng thật; không tự mở/chuyển dữ liệu thật trong lượt này.
- Android Keystore được triển khai nhưng chưa kiểm tra hardware/khôi phục tiến trình trên máy thật; unit test auth dùng token store giả.
- Chưa deploy backend hay chạy end-to-end Android→MySQL với tài khoản thật. Endpoint emulator mặc định `http://10.0.2.2:3000/`, release cần cấu hình HTTPS.
- SQLCipher, biometric/auto-lock và Gemini proxy/validation vẫn là các bước tiếp theo. Room hiện chưa mã hóa; API key Gemini vẫn thuộc luồng tích hợp cũ.
