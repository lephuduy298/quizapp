# Bước 3 — Account Isolation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Tách toàn bộ dữ liệu học tập/cài đặt local theo ID tài khoản backend và ngăn truy cập chéo qua UI, repository, callback hoặc tác vụ nền.

**Architecture:** Một Room database với ownerId, query có phạm vi và transaction kiểm tra quan hệ. SessionManager cấp lease/generation, đồng bộ đổi phiên với ghi dữ liệu. Legacy được cách ly rồi clone có xác nhận, không gán chủ tự động.

**Tech Stack:** Kotlin, Compose, Room 2.7.0, Coroutines/Flow, JUnit/Robolectric và Android instrumentation hiện có. Backend xác thực MySQL 8.4 không đổi.

**Spec:** `docs/superpowers/specs/2026-12-01-account-isolation-design.md`; kế thừa `2026-11-30-security-design.md` trong cùng thư mục.

**Trạng thái:** Đã triển khai ngày 01/12/2026 theo yêu cầu người dùng, gồm phần xác thực Android cần thiết của bước 2. Kết quả thực thi, điều chỉnh và giới hạn kiểm chứng ghi tại `docs/security/account-isolation-progress.md`. Checklist bên dưới giữ nguyên các đầu việc thiết kế ban đầu; báo cáo thực thi là nguồn xác nhận kết quả, không xem các bước demo trên thiết bị là đã chạy.

## Global Constraints

- Hoàn tất bước 2 trước khi tích hợp/phát hành bước 3; không lấy username/current_user làm owner thay thế.
- Giữ minSdk 24, Room 2.7.0, Kotlin/Compose hiện có; không thêm dependency nếu bộ test hiện tại đã đủ.
- owner runtime là UUID backend, không cho UI chọn owner; source legacy dùng namespace riêng theo spec.
- Schema Room version 5, exportSchema=true; không destructive migration hoặc tự chuyển chủ nội dung chung.
- Dữ liệu học tập ở thiết bị; không thêm API/MySQL table cho đề, lịch sử, kỹ năng hoặc ghi chú.
- Không SQLCipher/biometric trong bước này; chỉ dùng trạng thái phiên và chuẩn bị tương thích với bước 4–5.

## Review Focus

- A→B→A trong lúc AI/timer/query chờ: generation cũ không ghi hoặc cập nhật UI — Task 1/5.
- Query/mutation bằng ID, mixed batch và quan hệ đích của B: không sửa một phần và không rò nội dung — Task 3/4.
- Migration lúc thiếu owner hoặc ID đã xóa: không tự gán, không tái sử dụng ID snapshot — Task 2.
- Crash giữa Room và SharedPreferences/import lặp: không mất credential trước khi liên kết an toàn hoặc nhân bản dữ liệu — Task 6.
- Widget/reminder/stateIn giữ cache A sau logout, cold start hoặc reboot: không hiển thị dữ liệu cũ — Task 5/7.

## File Structure

Mọi đường dẫn sau tương đối với repository `quizapp`. Package prefix nguồn: `app/src/main/java/com/example/`.

- Sửa `security/SessionManager.kt` do bước 2 tạo; thêm `security/OwnerLease.kt` và lỗi truy cập `security/DataAccessException.kt`.
- Sửa `data/local/{Entities,Dao,LearningEntities,ReviewEntities,AppDatabase}.kt`; thêm `data/local/{LegacyEntities,LegacyImportDao,LegacyDataMigrator}.kt`; schema JSON v5 tại `app/schemas/` qua cấu hình KSP trong `app/build.gradle.kts`.
- Sửa `data/repository/{QuizRepository,LearningRepository,ReviewRepository,LearningDemo}.kt` và `DependencyContainer.kt`; không expose DAO cho presentation.
- Sửa `ui/{QuizViewModel,ReviewViewModel,AdaptivePracticeViewModel}.kt`, `MainActivity.kt`, `QuizApplication.kt`, screens tạo/chỉnh đề/ôn tập và thêm `ui/screens/LegacyDataImportScreen.kt`.
- Sửa UserManager hoặc lớp settings được bước 2 tách ra; `widget/{StudyProgressWidget,StudyWidgetUpdates}.kt`, `reminder/{ReviewDueReminder,StudyReminderHelper,StudyReminderReceiver}.kt`.
- Unit/Room tests mới: `app/src/test/java/com/example/security/`; migration/device tests: `app/src/androidTest/java/com/example/security/`; SQL fixture version 2/3/4 tại `app/src/androidTest/assets/security/`. Cập nhật toàn bộ test learning/review/widget đang gọi API repository cũ.

## Task 1: Hợp đồng owner và vòng đời phiên

**Files:** SessionManager/OwnerLease/DataAccessException, DependencyContainer; `OwnerAccessTest.kt`.

**Interfaces:** `OwnerLease(ownerId: String, generation: Long)`; `captureOwner(): OwnerLease`; `withOwnerWrite(lease: OwnerLease, block: suspend (ownerId: String) -> T): T` trên SessionManager. Session transition và write dùng cùng gate, thứ tự gate→Room. Lỗi typed gồm unauthenticated/stale-session/not-found-or-forbidden; UI không nhận nội dung của đối tượng bị từ chối.

- [ ] Viết `signedOutCannotCaptureOwner`, `usernameAndLegacyNamespaceCannotBecomePrincipal`, `oldLeaseRejectedAfterAtoBtoA`, `sessionTransitionCannotOvertakeWriteCommit`; test fake principal dùng UUID A=`11111111-1111-4111-8111-111111111111`, B=`22222222-2222-4222-8222-222222222222`.
- [ ] Chạy `./gradlew.bat :app:testDebugUnitTest --tests 'com.example.security.OwnerAccessTest'`, xác nhận RED do thiếu lease/gate.
- [ ] Triển khai theo spec, extend SessionManager bước 2; không tạo local-auth fallback. Không giữ mutex lúc gọi AI hoặc cancelAndJoin. Test coroutine dùng barrier kiểm tra thứ tự commit/transition thay vì sleep.
- [ ] Chạy lại test để GREEN; kiểm tra test phiên của bước 2 không hỏng; commit `feat: bind local data access to authenticated owner leases`.

## Task 2: Schema v5 và migration cách ly dữ liệu cũ

**Files:** Entities/Dao/LearningEntities/ReviewEntities/AppDatabase, LegacyEntities/LegacyImportDao, Gradle KSP; `OwnershipMigrationTest.kt`, SQL fixtures và test migration hiện có.

**Interfaces:** entities/PK/index/FK và namespace theo bảng trong spec; thêm `MIGRATION_4_5`, giữ đường 2→3→4→5. DAO legacy tách khỏi DAO normal. Link có trạng thái PENDING_SETTINGS/COMPLETE; map lưu sourceOwner/sourceType/sourceId/targetId theo owner đích.

- [ ] Viết fixture đúng schema cũ 2/3/4, gồm shared quiz/history, hai userKey, note/event, attempt tham chiếu câu đã xóa và sqlite_sequence lớn hơn MAX(id). Không tạo schema v3 bằng cách bớt bảng từ schema mới v5.
- [ ] Test migration cài mới/v2/v3/v4, giữ count/field/quan hệ, owner legacy đúng, normal query không thấy legacy; tạo câu mới có ID vượt cả ID snapshot đã xóa. Chạy test RED trước khi thêm migration.
- [ ] Rebuild bảng cần đổi PK/FK/unique index trong transaction; bảo toàn IDs, event key và sequence; namespace tiến độ cũ, không gán backend owner. Export JSON schema v5 qua KSP, không cần thêm thư viện Room testing nếu các fixture/raw SQLite test hiện tại đủ.
- [ ] Kiểm tra Room validate schema cuối, `PRAGMA foreign_key_check`, rollback khi migration lỗi; không fallback xóa DB. Chạy unit migration và `./gradlew.bat :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.example.security.OwnershipMigrationTest` khi có thiết bị.
- [ ] Commit `feat: migrate Room data into owner and legacy namespaces`; không phát hành riêng migration trước khi các repository được cập nhật.

## Task 3: Quyền sở hữu đề, thư mục, câu hỏi và lịch sử

**Files:** QuizRepository/Dao/Entities, DependencyContainer, caller CRUD/history; `QuizOwnershipTest.kt`.

**Interfaces:** `QuizRepository(db: AppDatabase, sessionManager: SessionManager)`. Giữ tên get/create/update/delete hiện có nếu phù hợp nhưng bỏ owner từ UI; create dùng DTO/fields không có ID/owner do caller chọn. DAO cần owner cho mọi list/get/mutation. `loadQuizAndSession(quizId,sessionId)` phải đọc một cặp thuộc cùng quiz/owner.

- [ ] Viết test A/B cho list/get/update/delete/move, add/update/delete question, history, cặp quiz/session; `getQuizById(B_ID)==null`, mutation B ném lỗi và row B không đổi. Mixed batch `[A_ID,B_ID]` từ chối toàn bộ; question ID của B kèm quizId A cũng bị từ chối.
- [ ] Chạy `./gradlew.bat :app:testDebugUnitTest --tests 'com.example.security.QuizOwnershipTest'`, xác nhận RED.
- [ ] Chuyển @Update/@Delete không scope thành query có owner hoặc kiểm tra+mutation trong cùng transaction; lấy owner qua lease. Move kiểm cả nguồn/đích; delete folder gỡ liên kết đúng owner trước xóa. Không cho @Insert(REPLACE) với ID tùy ý thay row của B.
- [ ] Truy vấn history/statistics theo owner; thêm câu AI hoặc tạo thủ công đều qua cùng repository. Không expose query toàn bộ dữ liệu cho presentation.
- [ ] GREEN bộ test mới và test quiz/review liên quan; commit `feat: enforce ownership for quizzes folders questions and history`.

## Task 4: Phân quyền ôn tập, sổ sai, kỹ năng và luyện thích ứng

**Files:** LearningRepository/ReviewRepository, LearningEntities/ReviewEntities, LearningDemo, engine test fixtures; `LearningOwnershipTest.kt`, `ReviewOwnershipTest.kt`.

**Interfaces:** cả repository nhận SessionManager. Bỏ tham số `user: String` ở progress/summary/rate/recordAnswer/annotate/start/answer/next/saveElapsed/finish; owner lấy từ phiên. Inject ReviewRepository vào LearningRepository, không tạo `ReviewRepository(db)` thiếu context bên trong answer. ReviewRepository có `internal suspend fun recordAnswerInTransaction(ownerId: String, questionId: Long, version: Int, option: Int, eventKey: String): Boolean`, chỉ gọi trong transaction/lease đã kiểm tra. Public recordAnswer và saveQuizSession cũng dùng helper này, không lấy lại mutex đang giữ.

- [ ] Test B không lọt vào ngân hàng, search/filter, summary/mastery, note/favorite hoặc phạm vi quiz/folder/skill của A. `classify([A_Q,B_Q])` không thay bất kỳ câu nào. Skill trùng subject/name được phép tồn tại riêng cho A/B.
- [ ] Test A không resume/answer/skip/finish session B; session A không nhận question/skill B. EventKey giống nhau ở hai owner không triệt tiêu nhau; event lặp trong một owner chỉ chấm một lần. Answer và lưu quiz session hoàn tất không deadlock, attempt/review/history commit hoặc rollback cùng nhau. Xóa câu A không cascade dữ liệu B; attempt snapshot của A vẫn giữ.
- [ ] Chạy hai test ownership để RED, sau đó thêm join quiz.ownerId cho mọi đường lấy câu; scope tất cả skills, attempts/progress/session và batch update. Preserve kiểm tra version, đáp án và idempotency hiện có.
- [ ] Scope `installDemo()` theo owner; kiểm tra dữ liệu tồn tại của A không khiến B bỏ qua demo hoặc sửa demo của A. Sửa fixture/test cũ gọi userKey thành fake authenticated principal.
- [ ] Chạy test mới và `--tests 'com.example.learning.*'`, GREEN rồi commit `feat: isolate review and adaptive learning by account`.

## Task 5: UI, Flow và tác vụ bất đồng bộ khi đổi tài khoản

**Files:** QuizViewModel/ReviewViewModel/AdaptivePracticeViewModel, MainActivity, callers screen; `AccountSwitchIsolationTest.kt`.

**Interfaces:** state/ViewModel keyed owner+generation; currentUser username chỉ hiển thị. Repository không dùng user do navigation gửi. AI tạo đề/giải thích, exam timer và saveElapsed capture lease từ lúc bắt đầu.

- [ ] Test A nhận dữ liệu, logout rồi B login: UI/list/statistics/note/preview/answers/explanations không còn A trước khi query B trả về; kiểm cả cache stateIn/WhileSubscribed và saved navigation.
- [ ] Dùng deferred/barrier fake AI: bắt đầu A, chuyển B hoặc A→B→A, trả response cũ; assert không có row/ghi chú/session mới và UI không cập nhật bằng response cũ. Thử timer tự nộp và callback lưu elapsed tương tự.
- [ ] Chạy test RED; triển khai owner-scoped combine/flatMapLatest, cancel scope và reset state/replay ngay khi đổi phiên. Gate mutation theo Task 1; network bên ngoài gate; không nuốt CancellationException rồi tiếp tục lưu.
- [ ] Khi mở lại history hoặc deep link, repository kiểm tra cả quyền và quan hệ ID; không tin entity đã có trong saved state/Intent. GREEN tests và commit `fix: discard stale account data and asynchronous results`.

## Task 6: Liên kết tài khoản cũ và import có xác nhận

**Files:** LegacyDataMigrator/LegacyImportDao/LegacyEntities, UserManager/settings, LegacyDataImportScreen và navigation; `LegacyImportTest.kt`, `LegacySettingsRecoveryTest.kt`.

**Interfaces:** `preview(localUsername,localPassword): LegacyImportPreview` yêu cầu owner lease hiện tại; `confirmImport(previewId): ImportResult` dùng preview gắn lease/source fingerprint, chỉ cho owner đã xác nhận. Không nhận backendUserId tùy ý. Service gọi riêng truy vấn legacy, không mở các namespace đó cho normal repositories.

- [ ] Test sai credential, username backend trùng legacy nhưng chưa chứng minh, B dùng lại link đã thuộc A, đổi phiên giữa preview/confirm: từ chối không clone/ghi link/xóa mật khẩu.
- [ ] Test closure và remap folder/quiz/question/skill/session/answersMap/baseline/review event/note; chỉ private progress của source đã xác thực; shared quiz history không xuất hiện trong thống kê riêng. A/B import cùng shared quiz nhận hai bản sao độc lập.
- [ ] Test confirm hai lần/concurrent/khởi động lại không nhân đôi; nguồn không đổi; nội dung đích hiện có không bị ghi đè. ID không phân giải giữ dưới dạng snapshot, không join sang nội dung B.
- [ ] Chạy RED, triển khai Room transaction clone+map+link PENDING_SETTINGS; copy settings bằng ownerId sau commit, không overwrite key đích; finalize/recover đúng thứ tự spec. Credential không lưu vào preview/journal/Intent, chỉ giữ tạm khi verify rồi bỏ.
- [ ] Fault injection trước Room commit, sau DB commit, trước/sau prefs commit và trước dọn credential: re-run hoàn tất hoặc rollback mà không mất dữ liệu; journal chỉ phục hồi cho principal đúng đích. Khi source có nhiều alias username cũ không thể ánh xạ settings chắc chắn, giữ nguồn và báo rõ phần chưa chuyển.
- [ ] GREEN tests, thao tác thủ công import/cancel/restart và commit `feat: import legacy learning data without assigning shared ownership`.

## Task 7: Settings, widget, reminder và nghiệm thu toàn bộ

**Files:** UserManager/settings sau bước 2, StudyProgressWidget/StudyWidgetUpdates, ReviewDueReminder/StudyReminderHelper/StudyReminderReceiver, QuizApplication; `AccountSettingsTest.kt`, `BackgroundOwnershipTest.kt`; `docs/security/account-isolation-verification.md`.

**Interfaces:** settings keyed ownerId, không nhận username để cấp quyền. Background callers dùng session-aware repositories; không gọi AppDatabase.getDatabase/DAO trực tiếp để bỏ qua principal. Notification/alarm/widget snapshot gắn lease, publish kiểm tra lại lease.

- [ ] Test streak/activity/reminder settings A/B độc lập; B chưa thiết lập nhận mặc định, không nhận cấu hình A. Hủy notification/alarm/snapshot cũ khi logout/chuyển account.
- [ ] Test cold start/reboot/widget click khi SignedOut/Locked chỉ có nội dung chung; sau restore đúng principal mới đọc dữ liệu. A đang query summary, B login trước publish: không đẩy số liệu A lên widget/notification B.
- [ ] Chạy RED, bỏ đường đọc UserManager.current_user/DAO trực tiếp để cấp quyền; kết nối luồng phiên và cập nhật/hủy background jobs. Không thêm biometric/timeout sớm; Task 5 bảo mật tổng thể sau này cung cấp trạng thái Locked.
- [ ] Chạy `./gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug`; chạy instrumentation security và regression widget trên thiết bị khi có. Nếu môi trường thiếu SDK/emulator/signing, ghi rõ kiểm tra chưa chạy; không đánh dấu đạt thay cho bằng chứng.
- [ ] Demo A/B trên cùng máy với dữ liệu riêng, thử ID chéo, chuyển account khi AI/timer chạy, import legacy và restart. Viết bảng rủi ro→test→kết quả thực tế/giới hạn; cập nhật README mô tả đề/thư mục giờ thuộc tài khoản, không còn dùng chung. Commit `test: verify complete account isolation across app entry points`.

## Tiến độ và điều kiện hoàn tất

Ước lượng **5–8 ngày công sau khi bước 2 đã hoàn tất**, chưa gồm chờ thiết bị/hạ tầng: session/schema 1–2 ngày; repository 1–2; UI/background 1–2; import/regression 2 ngày. Phần legacy là rủi ro lớn nhất và có thể cần thêm thời gian khi dữ liệu thực khác fixture.

Chỉ hoàn tất khi normal UI/repository/background không đọc được legacy hoặc dữ liệu B dưới principal A, mọi mutation giữ kiểm tra quan hệ/phiên trong transaction, migration không mất dữ liệu và có bằng chứng test. Không chạy migration trên dữ liệu thật chỉ từ việc duyệt tài liệu này.
