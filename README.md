<div align="center">
<img width="1200" height="475" alt="GHBanner" src="https://ai.google.dev/static/site-assets/images/share-ais-513315318.png" />
</div>

# QuizAI

QuizAI là ứng dụng Android hỗ trợ tạo đề trắc nghiệm và ôn tập thông minh với Gemini AI.

## Chức năng chính

- **Tạo đề:** Tạo thủ công hoặc dùng Gemini AI từ ảnh camera, ảnh thư viện hay yêu cầu văn bản; bổ sung câu hỏi vào đề có sẵn.
- **Quản lý đề và câu hỏi:** Thêm, sửa, xóa câu hỏi; xóa đề; tạo, đổi tên, xóa thư mục và di chuyển đề giữa các thư mục.
- **Luyện tập và thi thử:** Luyện không hẹn giờ với phản hồi đáp án ngay; thi đếm ngược, tự nộp khi hết giờ, chấm điểm và xem lại bài làm kèm giải thích AI.
- **Thống kê kết quả:** Xem lịch sử làm bài, điểm trung bình, tổng số lượt làm và tỉ lệ đạt.
- **Flashcard và lịch ôn:** Lật/vuốt thẻ, tự đánh giá mức ghi nhớ để lên lịch ôn lặp lại ngắt quãng.
- **Sổ câu sai:** Tự ghi nhận câu trả lời sai, thêm ghi chú, đánh dấu câu quan trọng; tìm theo nội dung/ghi chú và lọc theo môn, kỹ năng, bộ đề.
- **Luyện điểm yếu:** Xem bản đồ thông thạo kỹ năng; phân loại câu hỏi theo môn, kỹ năng, độ khó; chọn phạm vi và số câu luyện. Hệ thống chọn câu theo kết quả và mức tự tin, điều chỉnh độ khó, lưu phiên để tiếp tục và hiển thị tổng kết.
- **Thói quen và nhắc học:** Xem chuỗi ngày học và lịch ngày hoạt động; đặt giờ, ngày trong tuần để nhắc học và bật thông báo thẻ đến hạn ôn.
- **Widget màn hình chính:** Hai kiểu widget hiển thị chuỗi ngày học, số thẻ đến hạn và trạng thái học trong ngày; hỗ trợ làm mới và mở nhanh màn hình ôn tập.
- **Tài khoản:** Đăng ký, đăng nhập, đăng xuất trên thiết bị; tiến độ ôn tập và luyện thích ứng được lưu riêng theo tài khoản. Bộ đề và thư mục dùng chung trên thiết bị.

View your app in AI Studio: https://ai.studio/apps/e92190b3-3658-4119-b87e-0cbcf11c0e3c

## Run Locally

**Prerequisites:**  [Android Studio](https://developer.android.com/studio)


1. Open Android Studio
2. Select **Open** and choose the directory containing this project
3. Allow Android Studio to fix any incompatibilities as it imports the project.
4. Create a file named `.env` in the project directory and set `GEMINI_API_KEY` in that file to your Gemini API key (see `.env.example` for an example)
5. Remove this line from the app's `build.gradle.kts` file: `signingConfig = signingConfigs.getByName("debugConfig")`
6. Run the app on an emulator or physical device
