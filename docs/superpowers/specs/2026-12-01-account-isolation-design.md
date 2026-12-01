# Bước 3 — Thiết kế tách dữ liệu theo tài khoản

Ngày: 01/12/2026. Trạng thái: đã triển khai mã và kiểm thử migration trên fixture; chưa chạy migration trên dữ liệu thật. Kết quả và khác biệt so với thiết kế ban đầu tại `docs/security/account-isolation-progress.md`. Phần hiện trạng bên dưới ghi nhận checkout trước khi triển khai.

## Mục tiêu, phạm vi và điều kiện trước

Mỗi tài khoản chỉ đọc/ghi đề, thư mục, câu hỏi, lịch sử, kỹ năng, tiến độ, ghi chú và cài đặt của mình trên cùng thiết bị. Chặn cả thao tác bằng ID trực tiếp, callback cũ và tác vụ chạy nền, không chỉ lọc giao diện.

Kiến trúc người dùng đã chọn: backend TypeScript/Fastify/MySQL xác thực tài khoản; **dữ liệu học tập tiếp tục ở Room trên Android**. Không bổ sung API đồng bộ đề, chia sẻ đề, vai trò admin hay chuyển dữ liệu học tập lên MySQL. SQLCipher và biometric vẫn thuộc bước 4–5; bước 3 không tuyên bố chống root hoặc đọc file database bên ngoài ứng dụng.

Hiện backend bước 1 đã hoàn tất, Android vẫn dùng UserManager/username và chưa có AuthRepository/SessionManager. **Bước 2 phải hoàn tất trước khi tích hợp bước 3**: cung cấp ID bất biến từ backend và quản lý vòng đời phiên. Có thể chuẩn bị test/schema trước, nhưng không dùng username/current_user làm fallback cho owner mới và không phát hành bản chuyển đổi dở dang.

## Hiện trạng đã xác minh

- Room version 4, `exportSchema=false`; migration 2→3 và 3→4 đã có trong AppDatabase.kt.
- Entities.kt/Dao.kt: folders, quizzes, quiz_sessions chưa có owner; question kế thừa đề qua quizId. Nhiều mutation dùng @Update/@Delete hoặc ID đơn lẻ.
- LearningEntities.kt: skills unique toàn cục theo subject/name; ngân hàng câu hỏi và classify chưa có owner. LearningSession/QuestionAttempt đã có userKey nhưng đây là username do caller truyền.
- ReviewEntities.kt/ReviewRepository.kt: tiến độ/event có userKey, còn question/quiz/skill đọc từ ngân hàng chung; annotate/record nhận user tùy ý từ caller.
- QuizViewModel.loadQuizAndSession đọc riêng quiz/session mà chưa ràng buộc session.quizId; tạo đề AI có thể hoàn tất sau đổi tài khoản.
- ReviewViewModel/AdaptivePracticeViewModel giữ user và stateIn; chỉ đổi filter không đảm bảo xóa cache/replay của A khi B đăng nhập.
- StudyProgressWidget và ReviewDueReminder đọc database/UserManager trực tiếp; LearningDemo.install tạo ngân hàng dùng chung.
- UserManager còn lưu streak, ngày hoạt động, nhắc học theo hậu tố username; một số key dùng tên gốc, một số dùng tên chuẩn hóa.

## Các hướng và lựa chọn đề xuất

1. Lọc UI: sửa ít nhưng repository/ID/callback và tác vụ nền vẫn truy cập chéo; không đáp ứng yêu cầu.
2. **Một Room database, owner rõ ràng, kiểm tra ở repository và query DAO:** tiếp nối thiết kế đã lập, giữ migration tập trung và tương thích SQLCipher bước 4. Đây là phương án đề xuất.
3. Database riêng mỗi tài khoản: cách ly file tốt hơn nhưng phải đổi toàn bộ singleton, observer, migration và quản lý khóa; không chọn trong phạm vi hiện tại.

## Hợp đồng phiên và quyền truy cập

- Bước 2 cung cấp `SessionManager.state`, `generation`, `requireUnlockedOwnerId()`. owner mới là UUID backend đã xác thực; username chỉ để hiển thị. Repository không nhận owner/user từ UI.
- Bổ sung `OwnerLease(ownerId: String, generation: Long)` lấy từ phiên hiện tại; lease không phải bằng chứng tự cấp, phải so với SessionManager trước sử dụng.
- `captureOwner(): OwnerLease` chỉ thành công khi có phiên local được phép truy cập. Không có phiên: danh sách rỗng, thao tác bị từ chối; không có owner mặc định guest.
- `withOwnerWrite(lease, block)` và việc đổi/logout/lock phiên dùng cùng mutex. Lấy session gate trước Room transaction; không đợi network hoặc join coroutine trong gate. Nếu ghi đang commit, nó phải hoàn tất trước khi chuyển phiên có hiệu lực; request có lease cũ khi lấy gate phải bị từ chối. Không chỉ kiểm tra generation một lần trước một transaction có thể chạy muộn.
- Gate chỉ lấy một lần ở thao tác ngoài cùng. Khi LearningRepository ghi attempt rồi cập nhật review hoặc ReviewRepository lưu history rồi chấm nhiều câu, dùng helper nội bộ đã có owner/transaction; không gọi lại public method lấy cùng mutex vì Mutex không reentrant.
- Tác vụ dài lấy lease lúc bắt đầu, chạy network ngoài gate, kiểm tra lại lease trong gate khi ghi và khi cập nhật UI. A→B→A vẫn đổi generation, không chấp nhận response của phiên A trước đó.
- Flow kết hợp dữ liệu bên trong nhánh cùng owner/generation, hủy nhánh cũ khi đổi phiên. Xóa state/replay/UI cũ ngay tại chuyển phiên, không đợi timeout WhileSubscribed hay emission từ database mới.
- Đọc theo ID không thuộc owner trả null/lỗi chung “Không tìm thấy hoặc không có quyền”; mutation từ chối toàn bộ, không sửa một phần batch. DAO chứa owner trong WHERE/join; không expose database/DAO trực tiếp qua container cho UI/widget.

## Schema Room version 5

| Dữ liệu | Thay đổi |
|---|---|
| folders, quizzes, quiz_sessions, skills | Thêm ownerId TEXT NOT NULL; index theo owner và thứ tự danh sách. Skill unique theo ownerId/subject/name. |
| questions | Không lặp ownerId; mọi đọc/ghi join về quiz của owner. Gán skill kiểm tra skill và quiz cùng owner trong transaction. |
| learning_sessions, question_attempts | Đổi userKey thành ownerId; index owner/session. Snapshot attempt giữ được sau khi câu hỏi bị xóa; không thêm cascade phá lịch sử. |
| review_progress, review_events | Đổi userKey thành ownerId, giữ PK owner/question và owner/eventKey, giữ index lịch ôn. Mỗi ghi kiểm tra câu hỏi thuộc quiz của owner. |
| legacy_account_links | legacyUserKey làm PK, ownerId đích và trạng thái PENDING_SETTINGS/COMPLETE. Một tài khoản legacy không tự liên kết lại sang backend account khác. |
| legacy_import_map | PK ownerId/sourceType/sourceOwner/sourceId; targetId, phục vụ clone và retry không nhân đôi. |

- Giữ ID số và quan hệ hiện có; migration bảo toàn sqlite_sequence, kể cả các ID snapshot đã bị xóa, để không tái dùng ID cũ cho nội dung mới.
- Quiz phải thuộc cùng owner với folder đích; history phải thuộc đúng quiz và owner. Dùng unique composite (id,ownerId) và FK composite cho quiz→folder/history→quiz khi rebuild bảng. Với folder FK dùng NO ACTION, xóa folder phải gỡ folderId của chính các đề cùng owner trong transaction rồi mới xóa; không dùng SET NULL composite vì sẽ xóa cả ownerId.
- Question/skill và các snapshot không thể áp FK composite tương đương thì kiểm tra quan hệ bằng SQL có owner trong cùng transaction. Không thêm FK làm mất snapshot mồ côi đã tồn tại hợp lệ theo schema cũ.
- Không dùng REPLACE để tạo mới với ID do UI gửi, tránh ghi đè/xóa cascade đối tượng của B. Tạo mới chỉ dùng ID=0; cập nhật nhận ID và các trường cho phép, owner không được thay đổi.

## Dữ liệu legacy và nhập lại

- Migration không biết ai sở hữu nội dung dùng chung. Namespace owner dành riêng: `legacy:shared` cho nội dung/lịch sử chưa có owner; `legacy:user:<userKey>` cho tiến độ riêng cũ. Normal repository chỉ chấp nhận UUID của principal, không nhận các namespace này. Không tự gán cho người đăng nhập đầu tiên.
- Import là ngoại lệ riêng có kiểm soát: đăng nhập backend và kiểm tra credential local cũ tại thiết bị; tên tài khoản trùng nhau không đủ. Không gửi mật khẩu legacy lên backend, không log hoặc đưa mật khẩu vào journal.
- Preview hiển thị số đề/câu/kỹ năng/tiến độ sẽ nhập và lời giải thích nội dung dùng chung không có bằng chứng sở hữu. Người dùng xác nhận mới clone nội dung vào owner đích. Nguồn được giữ nguyên, A/B nhập cùng đề sẽ có bản sao độc lập.
- Chỉ clone tiến độ/ghi chú/attempt/session thuộc tài khoản legacy đã xác thực. Không nhập tiến độ của username khác. Lịch sử quiz_sessions cũ không có chủ được giữ cách ly, không tự đưa vào thống kê riêng và không gán chủ chỉ vì người dùng chọn nhập đề.
- Tính closure quan hệ trước preview: quiz/folder/question/skill, phạm vi phiên luyện, currentQuestionId, answersMap, baseline và event liên quan. Phiên phạm vi toàn bộ ngân hàng cần nhập cả ngân hàng legacy cần thiết; preview phải thể hiện điều này. Remap toàn bộ ID qua bảng ánh xạ.
- Snapshot tham chiếu câu/kỹ năng đã xóa vẫn được giữ, đánh dấu không phân giải ở UI; không join sang dữ liệu của tài khoản khác hoặc đưa vào tính mastery của nội dung mới. Phiên đang dở có câu không còn tồn tại dùng luồng “câu đã thay đổi/bỏ qua”, không tự chấm hay tự trả lời.
- Một Room transaction ghi clone/map/link PENDING_SETTINGS. Sau commit, chuyển settings theo ownerId bằng SharedPreferences.commit trên IO, không ghi đè settings đích đã có; giữ key nguồn nếu chưa hoàn tất. Cuối cùng đánh dấu COMPLETE và dọn đúng credential legacy đã chuyển. Crash từng chặng phải chạy lại được dựa trên link đích hiện tại, không đòi lại credential đã xóa và không copy hai lần.
- Không đổi owner của một tài khoản legacy đã liên kết, không tự xóa các tài khoản chưa chuyển. Chuyển nhiều legacy accounts vào một backend account chỉ nhập thêm nội dung mới, không ghi đè ghi chú/tiến độ/settings đã có.

## Những luồng bắt buộc bao phủ

CRUD folder/quiz/question; move quiz; thêm câu vào đề AI có sẵn; tạo thủ công; history/score/summary; load cặp quiz/session; flashcard/sổ sai/note/favorite/search; classify/mastery/phạm vi luyện; resume/answer/skip/finish; streak/activity/reminder settings; demo; widget, alarm sau reboot và thông báo còn hiển thị.

Widget/reminder lấy owner từ phiên đã được bước 2 khôi phục, không đọc current_user để cấp quyền. SignedOut hoặc Locked: nội dung chung, xóa snapshot riêng và hủy notification/alarm cũ. Unlocked: chỉ số đúng owner; kiểm tra lease lần nữa trước publish. Callback Intent không chứa owner đáng tin; vào Activity phải qua kiểm tra phiên. Bước 5 bổ sung biometric và lock timeout, không xây dựng sớm ở bước này.

## Nghiệm thu và giới hạn

Test hai backend UUID A/B với dữ liệu khác nhau, gọi thẳng repository bằng ID của B, mixed batch, chuyển phiên trong lúc ghi/network và migration các version cũ. Bản mới không làm mất dữ liệu legacy; không khẳng định chứng minh được chủ dữ liệu trước đây vốn dùng chung. Chưa cần sửa backend/MySQL schema cho bước 3.
