from docx import Document
from docx.shared import Inches, Pt, RGBColor
from docx.oxml import OxmlElement
from docx.oxml.ns import qn
from docx.enum.table import WD_TABLE_ALIGNMENT, WD_CELL_VERTICAL_ALIGNMENT
from docx.enum.text import WD_ALIGN_PARAGRAPH
from pathlib import Path

ROOT = Path(__file__).resolve().parent
doc = Document()
s = doc.sections[0]
s.page_width, s.page_height = Inches(8.5), Inches(11)
s.top_margin = s.bottom_margin = Inches(.65)
s.left_margin = s.right_margin = Inches(.7)
for name in ['Normal', 'Title', 'Subtitle', 'Heading 1', 'Heading 2']:
    st = doc.styles[name]
    st.font.name = 'Calibri'
    st.font.color.rgb = RGBColor(0, 0, 0)
normal = doc.styles['Normal']
normal.font.size = Pt(11)
normal.paragraph_format.space_after = Pt(6)
normal.paragraph_format.line_spacing = 1.08
doc.styles['Title'].font.size = Pt(23)
doc.styles['Heading 1'].font.size = Pt(16)
doc.styles['Heading 2'].font.size = Pt(12)
header = s.header.paragraphs[0]
header.text = 'QUIZAI    |    PHÂN TÍCH DỮ LIỆU VÀ BẢO MẬT'
header.runs[0].font.size = Pt(9)
foot = s.footer.paragraphs[0]
foot.alignment = WD_ALIGN_PARAGRAPH.RIGHT
foot.add_run('Trang ').font.size = Pt(9)
field = OxmlElement('w:fldSimple'); field.set(qn('w:instr'), 'PAGE'); foot._p.append(field)

def p(text): doc.add_paragraph(text)
def h(text): doc.add_heading(text, 1)
def page(): doc.add_page_break()
def table(headers, rows, widths):
    t = doc.add_table(rows=1, cols=len(headers))
    t.alignment = WD_TABLE_ALIGNMENT.CENTER
    t.autofit = False
    pr = t._tbl.tblPr
    borders = OxmlElement('w:tblBorders')
    for edge in ['top', 'left', 'bottom', 'right', 'insideH', 'insideV']:
        el = OxmlElement('w:'+edge); el.set(qn('w:val'), 'single'); el.set(qn('w:sz'), '4'); el.set(qn('w:color'), 'D9D9D9'); borders.append(el)
    pr.append(borders)
    for i,w in enumerate(widths): t.columns[i].width = Inches(w)
    for j,text in enumerate(headers): t.rows[0].cells[j].text = text
    repeat = OxmlElement('w:tblHeader'); t.rows[0]._tr.get_or_add_trPr().append(repeat)
    for row in rows:
        for c,text in zip(t.add_row().cells,row): c.text = text
    for ri,row in enumerate(t.rows):
        cant = OxmlElement('w:cantSplit'); row._tr.get_or_add_trPr().append(cant)
        for ci,c in enumerate(row.cells):
            c.width = Inches(widths[ci]); c.vertical_alignment = WD_CELL_VERTICAL_ALIGNMENT.CENTER
            tcpr=c._tc.get_or_add_tcPr()
            shd=OxmlElement('w:shd'); shd.set(qn('w:fill'), 'DCE6F1' if ri==0 else ('F5F7FA' if ri%2==0 else 'FFFFFF')); tcpr.append(shd)
            margins=OxmlElement('w:tcMar')
            for side in ['top','bottom','left','right']:
                x=OxmlElement('w:'+side); x.set(qn('w:w'),'85'); x.set(qn('w:type'),'dxa'); margins.append(x)
            tcpr.append(margins)
            for par in c.paragraphs:
                par.paragraph_format.space_after=Pt(2)
                par.paragraph_format.space_before=Pt(2)
                par.paragraph_format.line_spacing=1.03
                for r in par.runs: r.font.size=Pt(10); r.bold=(ri==0)
    doc.add_paragraph().paragraph_format.space_after=Pt(1)

doc.add_paragraph('Phân tích dữ liệu và bảo mật ứng dụng QuizAI', 'Title')
p('Tài liệu phục vụ môn học An toàn bảo mật trong phát triển phần mềm di động')
p('QuizAI hỗ trợ tạo đề bằng Gemini AI, luyện thi, flashcard và ôn tập thích ứng. Phần lớn dữ liệu được lưu trên điện thoại; ảnh và nội dung câu hỏi được gửi tới Gemini khi người dùng sử dụng tính năng AI.')
p('Trọng tâm bảo vệ là tài khoản, dữ liệu học tập cá nhân và khóa Gemini. Tài liệu phân biệt hiện trạng đã quan sát trong mã nguồn với biện pháp đề xuất; các biện pháp chưa được xem là đã triển khai.')
h('1 Phân loại dữ liệu và nơi lưu trữ hiện tại')
table(['Nhóm dữ liệu', 'Thành phần quản lý và nơi lưu', 'Yêu cầu bảo vệ'], [
('Tài khoản', 'UserManager; SharedPreferences user_auth_prefs. Mật khẩu đang lưu dạng rõ.', 'Rất cao; bảo vệ thông tin xác thực.'),
('Phiên đăng nhập', 'UserManager và QuizViewModel; current_user trong preferences và trạng thái RAM.', 'Rất cao; chống giả mạo phiên.'),
('Đề và thư mục', 'QuizRepository; Room: folders, quizzes. Dùng chung trên thiết bị.', 'Trung bình; cao nếu có tài liệu riêng.'),
('Câu hỏi và đáp án', 'QuizRepository, LearningRepository; Room: questions, skills.', 'Bảo vệ tính toàn vẹn; mức bí mật tùy mục đích.'),
('Lịch sử thi thường', 'QuizRepository, ReviewRepository; Room: quiz_sessions. Chưa có trường chủ sở hữu.', 'Cao; điểm và câu trả lời là dữ liệu riêng.'),
('Luyện thích ứng', 'LearningRepository; Room: learning_sessions, question_attempts; có userKey.', 'Cao; phản ánh năng lực và mức tự tin.'),
], [1.35,3.65,2.1])

page()
h('2 Dữ liệu ôn tập và dữ liệu trao đổi bên ngoài')
table(['Nhóm dữ liệu', 'Thành phần quản lý và nơi lưu', 'Yêu cầu bảo vệ'], [
('Ôn tập và sổ câu sai', 'ReviewRepository; Room: review_progress, review_events; lưu lịch ôn, ghi chú, lần sai, đánh dấu.', 'Cao; dữ liệu cá nhân theo userKey.'),
('Thói quen và lịch nhắc', 'UserManager; user_auth_prefs lưu streak, ngày hoạt động, giờ và ngày nhắc.', 'Trung bình; bảo vệ quyền riêng tư.'),
('Trạng thái nhắc ôn', 'ReviewReminderController; preferences review_due_reminders lưu dấu các mục đã thông báo.', 'Trung bình; tránh nhắc trùng, sai tài khoản.'),
('Ảnh và prompt AI', 'CameraScanScreen, AIRepository; ảnh được xử lý thành Bitmap/Base64 trong RAM rồi gửi Gemini. Ảnh gốc thư viện nằm ngoài vùng lưu của app.', 'Cao nếu ảnh chứa thông tin cá nhân.'),
('Phản hồi AI', 'AIRepository và ViewModel; phản hồi trong RAM, đề được lưu Room; có log nội dung AI.', 'Kiểm tra độ hợp lệ, tính đúng đắn và giới hạn kích thước.'),
('PDF xuất đề', 'ManageQuestionsScreen; lưu cacheDir, chia sẻ qua FileProvider. Nội dung hiện có đáp án tham khảo.', 'Kiểm soát xuất, chia sẻ và bản sao.'),
('Khóa Gemini', 'Cấu hình build và AIRepository; đọc từ BuildConfig.GEMINI_API_KEY trong app.', 'Rất cao; khóa có thể bị trích xuất từ APK.'),
], [1.35,3.65,2.1])
p('Room quản lý SQLite, không tự mã hóa dữ liệu. SharedPreferences private được sandbox Android bảo vệ nhưng nội dung không mặc nhiên được mã hóa. Nguy cơ đọc file nội bộ giả định người tấn công đã lấy được dữ liệu app hoặc kiểm soát thiết bị; app thông thường khác không tự do đọc được các file này.')
p('Ảnh đầu vào, phản hồi Gemini và Intent từ bên ngoài cần được coi là dữ liệu chưa đáng tin cậy. Không gửi mật khẩu, token hoặc toàn bộ lịch sử học tập cho AI khi tác vụ không cần chúng.')

page()
h('3 Phân chia trách nhiệm quản lý và lưu trữ')
p('Đề xuất giữ khả năng học offline, đồng thời bổ sung backend nhỏ cho xác thực và truy cập AI. Backend chưa có trong kiến trúc hiện tại và không bắt buộc phải lưu toàn bộ tiến độ học tập.')
table(['Khu vực', 'Dữ liệu và trách nhiệm', 'Biện pháp chính'], [
('Ứng dụng Android', 'Giao diện, luyện offline, xử lý ảnh, lịch ôn và cache.', 'Kiểm tra đầu vào; tự khóa; truy cập đúng tài khoản.'),
('Room trên thiết bị', 'Đề, câu hỏi, lịch sử, ghi chú và tiến độ.', 'Mã hóa DB; gắn chủ sở hữu; transaction và migration an toàn.'),
('Preferences hoặc DataStore', 'Tùy chọn giao diện, lịch nhắc và cấu hình không nhạy cảm.', 'Không lưu mật khẩu rõ; không coi tên tài khoản là bằng chứng xác thực.'),
('Android Keystore', 'Khóa mật mã bảo vệ dữ liệu hoặc token trên thiết bị.', 'Hạn chế xuất khóa; có thể yêu cầu xác thực trước khi dùng khóa.'),
('Backend đề xuất', 'Xác thực, quản lý phiên, quyền API và quota Gemini.', 'Xác minh token; lấy danh tính từ phiên đã xác thực; kiểm tra lại đầu vào.'),
('Kho bí mật backend', 'Khóa Gemini và bí mật ký token.', 'Giới hạn quyền; thay khóa khi cần; không trả bí mật về app.'),
('Dịch vụ Gemini', 'Tạo đề hoặc giải thích từ nội dung cần thiết.', 'Tối thiểu hóa dữ liệu gửi đi; thông báo rõ cho người dùng.'),
('Cache chia sẻ', 'PDF được chủ động xuất.', 'Thư mục riêng; cấp quyền đọc tạm; dọn file theo thời hạn.'),
], [1.45,2.85,2.8])
doc.add_heading('Luồng xử lý AI đề xuất', 2)
p('Ảnh hoặc yêu cầu → Android kiểm tra và xem trước → Backend xác thực và kiểm tra quota → Gemini xử lý → Backend trả kết quả → Android kiểm tra phản hồi → Room lưu dữ liệu hợp lệ.')
p('Keystore bảo vệ khóa mật mã, không phải nơi chứa toàn bộ DB hoặc trực tiếp chứa mọi token. Token có thể được mã hóa trong vùng lưu riêng bằng khóa do Keystore bảo vệ. Mã hóa DB không thay thế kiểm tra quyền truy cập.')

page()
h('4 Phân tích nguy cơ và biện pháp ưu tiên')
p('Mức ưu tiên là đánh giá định tính theo tác động và cấu trúc hiện tại, chưa phải kết quả kiểm thử khai thác.')
table(['Nguy cơ và hậu quả', 'Tình huống', 'Biện pháp đề xuất', 'Ưu tiên'], [
('Lộ mật khẩu, chiếm tài khoản', 'Lấy được preferences hoặc bản sao dữ liệu có mật khẩu rõ.', 'Băm bằng Argon2id hoặc PBKDF2 phù hợp, có salt ngẫu nhiên. Nếu có backend, lưu hash phía server.', 'Rất cao'),
('Lạm dụng khóa Gemini, tốn quota và chi phí', 'Trích xuất khóa từ APK hoặc log.', 'Giữ khóa ở backend; xác thực API; rate limiting, quota; thay khóa khi xác nhận bị lộ.', 'Rất cao'),
('Rò rỉ qua log', 'BODY logging ghi URL có khóa, ảnh Base64, prompt và phản hồi.', 'Tắt BODY logging bản release; che bí mật cả khi debug; bỏ log nội dung AI.', 'Rất cao'),
('Truy cập chéo tài khoản', 'Lịch sử thi thường chưa có trường chủ sở hữu.', 'Thêm userId; kiểm tra chủ sở hữu ở mọi thao tác đọc, cập nhật và xóa.', 'Rất cao'),
('Giả mạo trạng thái đăng nhập', 'Sửa được current_user hoặc can thiệp tiến trình.', 'Tự khóa; xác thực lại; backend xác minh token. Không chỉ dựa vào tên tài khoản.', 'Cao'),
('Lộ dữ liệu học tập', 'Lấy được file DB trên thiết bị bị xâm phạm.', 'SQLCipher tích hợp Room; bảo vệ khóa bằng Keystore; kiểm soát backup và khôi phục.', 'Cao'),
('Sai đầu ra AI hoặc quá tải dữ liệu', 'Chỉ số đáp án ngoài mảng, nội dung dài hoặc quá nhiều câu.', 'Kiểm tra schema và nghiệp vụ; giới hạn số câu, độ dài, kích thước; chỉ lưu dữ liệu hợp lệ.', 'Cao'),
], [1.5,1.65,3.25,.7])
p('Băm mật khẩu cần dùng hàm chuyên dụng; SHA-256 đơn thuần không phù hợp. Việc giới hạn đăng nhập cục bộ có thể bị vượt qua khi người tấn công kiểm soát hoàn toàn thiết bị; giới hạn truy cập API phải được thực thi tại backend.')

page()
h('5 Nguy cơ từ ảnh chia sẻ và vòng đời dữ liệu')
table(['Nguy cơ và hậu quả', 'Tình huống', 'Biện pháp đề xuất', 'Ưu tiên'], [
('Ảnh gây cạn bộ nhớ', 'Giải mã ảnh có số pixel rất lớn dẫn đến OOM.', 'Đọc kích thước trước; lấy mẫu khi giải mã; giới hạn dung lượng và pixel; đóng stream.', 'Cao'),
('Lộ thông tin cá nhân cho AI', 'Ảnh có họ tên, mã sinh viên hoặc tài liệu riêng.', 'Cho xem trước, cắt ảnh; giải thích nơi nhận dữ liệu; chỉ gửi nội dung cần thiết.', 'Cao'),
('Rò rỉ PDF và đáp án', 'Chia sẻ nhầm; file tạm tồn tại lâu; đường dẫn chia sẻ rộng.', 'Tùy chọn có hoặc không có đáp án; thư mục FileProvider riêng; tên file an toàn; dọn cache.', 'TB–cao'),
('Mất dữ liệu hoặc mất khả năng giải mã', 'Xóa đề kéo theo dữ liệu liên quan; migration lỗi; mất khóa.', 'Cảnh báo tác động xóa; transaction; kiểm thử migration; chính sách backup và khôi phục khóa.', 'Cao'),
('Lộ hoạt động qua widget và thông báo', 'Người khác nhìn màn hình hoặc số liệu tài khoản cũ chưa cập nhật.', 'Tùy chọn ẩn số liệu; nội dung tối thiểu; làm mới khi đổi tài khoản.', 'Trung bình'),
('Mất kiểm soát qua sao lưu', 'Quy tắc backup hiện còn dạng mẫu; dữ liệu xác thực có thể được đưa vào bản sao.', 'Loại phiên và bí mật khỏi cloud backup và device transfer; không phục hồi phiên cũ mặc định.', 'Cao'),
], [1.5,1.65,3.25,.7])
doc.add_heading('Giới hạn cần trình bày rõ', 2)
p('Prompt injection trong luồng hiện tại chủ yếu có thể làm lệch nội dung hoặc đầu ra AI; chưa thấy AI được cấp công cụ quản trị hoặc truy cập DB. Biện pháp trọng tâm là giới hạn quyền, không đưa bí mật vào prompt và kiểm tra đầu ra; không cam kết chặn hoàn toàn prompt injection.')
p('Nếu mở rộng thành thi chính thức, đáp án, thời gian và chấm điểm cần do server kiểm soát. Mã hóa DB, R8, phát hiện root hoặc chặn chụp màn hình chỉ là lớp bổ trợ, không bảo đảm điểm số đáng tin cậy khi mọi logic nằm trên client.')

page()
h('6 Quyền sở hữu và vòng đời dữ liệu')
table(['Dữ liệu', 'Chính sách đề xuất'], [
('Đề, thư mục, kỹ năng', 'Hiện dùng chung. Cần quy định rõ ai được sửa và xóa; nếu có đề riêng thì bổ sung chủ sở hữu và quyền chia sẻ.'),
('Lịch sử, điểm, câu trả lời', 'Riêng từng tài khoản; dùng ID ổn định. Lịch sử cũ chưa rõ chủ sở hữu không tự gán cho người đăng nhập tiếp theo.'),
('Tiến độ, ghi chú, sổ câu sai', 'Chỉ chủ sở hữu được đọc, cập nhật và xóa. Repository lấy danh tính từ phiên hiện tại.'),
('Lịch nhắc và streak', 'Theo tài khoản; không hiển thị nhầm sau đăng xuất hoặc đổi tài khoản.'),
('Khóa Gemini', 'Do hệ thống quản lý ở backend; người dùng app không được đọc.'),
('PDF đã chia sẻ', 'Người nhận có thể giữ bản sao; xóa file trong app không xóa được bản sao bên ngoài.'),
], [1.8,5.3])
doc.add_heading('Quản lý theo từng giai đoạn', 2)
p('Thu thập và xử lý: chỉ lấy dữ liệu cần thiết; xin quyền đúng lúc; kiểm tra ảnh, prompt và phản hồi; không ghi nội dung nhạy cảm vào log.')
p('Lưu trữ: gắn chủ sở hữu; bảo vệ khóa; sử dụng transaction và kiểm thử migration. Khi khôi phục backup phải xác nhận còn khả năng giải mã dữ liệu.')
p('Đăng xuất: xóa phiên và dữ liệu riêng đang hiển thị trong RAM; hủy tác vụ riêng còn chạy; cập nhật widget và thông báo. Không tự xóa toàn bộ lịch sử đã lưu.')
p('Xóa tài khoản: xóa dữ liệu riêng theo ID; xác định cách xử lý dữ liệu dùng chung, file tạm, backup và dữ liệu backend nếu có. Nên cung cấp cách xuất dữ liệu trước khi xóa.')
doc.add_heading('Thứ tự triển khai và kiểm chứng', 2)
p('1. Sửa mật khẩu và log; kiểm tra không còn mật khẩu rõ hoặc khóa API trong log phát hành.\n2. Tách lịch sử theo tài khoản; thử A làm bài rồi B đăng nhập để kiểm tra không truy cập chéo.\n3. Bổ sung backend Gemini; kiểm tra yêu cầu thiếu xác thực và vượt quota bị từ chối.\n4. Kiểm tra ảnh và đầu ra AI; thử ảnh lớn, JSON lỗi và đáp án ngoài chỉ số.\n5. Mã hóa DB và quản lý phiên; thử khóa ứng dụng, mất khóa và khôi phục dữ liệu.\n6. Hoàn thiện backup, PDF, widget và bản release; kiểm tra phạm vi chia sẻ và dữ liệu còn lại sau đăng xuất.')
p('Phạm vi đánh giá: phân tích tĩnh từ mã nguồn; chưa sửa ứng dụng hoặc kiểm thử xâm nhập. Các cơ chế được nêu dưới dạng đề xuất cần được triển khai và kiểm chứng trước khi công bố là đã đáp ứng.')

doc.core_properties.title = 'Phân tích dữ liệu và bảo mật ứng dụng QuizAI'
doc.core_properties.subject = 'Dữ liệu, quản lý lưu trữ, nguy cơ và biện pháp bảo vệ'
doc.save(ROOT / 'Phan_tich_du_lieu_va_bao_mat_QuizAI.docx')
print(ROOT / 'Phan_tich_du_lieu_va_bao_mat_QuizAI.docx')
