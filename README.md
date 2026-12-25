# TT Unsave Helper (Android 11–15)

Ứng dụng Android dùng **AccessibilityService** để tự động:
1. Quét màu biểu tượng **Lưu (Bookmark)** trong khung vàng nét đứt.
2. Nếu thấy **màu cam/vàng (`#FACE15`)** → chạm đúng tâm biểu tượng để bỏ lưu.
3. Chờ & kiểm tra ảnh chụp màn hình cho tới khi biểu tượng chuyển sang **màu trắng**.
4. Chờ thêm `afterUnsaveMs` (mặc định `2000ms`) rồi **vuốt lên** sang video tiếp theo.
5. Nếu nút vốn đã **màu trắng** → bỏ qua không chạm, vuốt lên luôn.
6. Nếu hết đợt (`250` video) hoặc liên tục không đổi màu trắng (`4` lần) → **tự nghỉ (cooldown)** rồi **tự chạy tiếp** (có nút **Chạy ngay** và **Dừng** trên thanh nổi).
7. Nếu không thấy nút Lưu (có thể gặp CAPTCHA/popup/hết danh sách) hoặc rời khỏi TikTok → **tự dừng an toàn**.

## Cách build file `.apk` online bằng GitHub Actions (không cần cài gì lên máy)

1. Tạo 1 repository mới trên [GitHub](https://github.com/new) (để **Private** hay **Public** đều được).
2. Upload **toàn bộ nội dung bên trong thư mục `TikTokUnsaveAndroid/`** lên nhánh `main` (đảm bảo giữ nguyên thư mục ẩn `.github/workflows/build-apk.yml` ở gốc repo).
   - Hoặc dùng Git từ thư mục này:
     ```powershell
     git init
     git add .
     git commit -m "Initial TT Unsave Helper"
     git branch -M main
     git remote add origin https://github.com/<tai-khoan>/<ten-repo>.git
     git push -u origin main
     ```
3. Mở tab **Actions** trên GitHub → chọn workflow **Build Android APK** → chờ khoảng 2–4 phút build xong.
4. Bấm vào lần chạy xanh ✓ → mục **Artifacts** → tải **`TT-Unsave-Helper-debug-apk`** về và giải nén để lấy file `app-debug.apk`.

## Cách cài & dùng trên Android 13 / 14 / 15

1. Chép `app-debug.apk` vào điện thoại và cài đặt.
2. **Mở khóa "Cài đặt bị hạn chế" (bắt buộc trên Android 13+):**
   - Vào **Cài đặt → Ứng dụng → TT Unsave Helper → dấu 3 chấm góc trên phải → Cho phép cài đặt bị hạn chế**.
3. Mở **TT Unsave Helper**:
   - Bật **Hiển thị đè** (khuyến nghị) và **Quyền Trợ năng** (`TT Unsave Helper`).
   - Bấm **Hiện thanh nổi** → **Mở TikTok**.
4. Trong TikTok: vào **Hồ sơ → Yêu thích → mở video đầu tiên**.
5. Kéo **ô vàng nét đứt** bao trọn biểu tượng **Lưu (Bookmark)** bên phải video.
6. Bấm nút **`Test`** trên thanh nổi:
   - Thử trên 1 video đã lưu phải báo **`CAM (đã lưu)`**.
   - Thử trên 1 video chưa lưu phải báo **`TRẮNG (chưa lưu)`**.
7. Bấm **`Chạy`**. Khi muốn dừng thì bấm **`Dừng`** hoặc chuyển ra khỏi TikTok.

## Lưu ý
- Giới hạn bỏ lưu là do **server TikTok** áp dụng trên tài khoản, app Android vẫn nên chạy từng đợt (`250` video) rồi nghỉ (`30–60` phút).
- Nếu TikTok hiện **CAPTCHA**, app sẽ dừng lại — bạn tự hoàn tất xác minh rồi bấm `Chạy` tiếp.
- Ứng dụng chạy hoàn toàn cục bộ trên máy, **không có quyền Internet** (`INTERNET` permission không được khai báo trong `AndroidManifest.xml`).
