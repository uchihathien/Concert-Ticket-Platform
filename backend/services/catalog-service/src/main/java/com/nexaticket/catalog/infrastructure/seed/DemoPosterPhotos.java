// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.catalog.infrastructure.seed;

import java.net.URI;
import java.util.Map;
import java.util.Optional;

/**
 * Ảnh chụp thật cho từng sự kiện mẫu.
 *
 * <h2>Vì sao có bảng này bên cạnh {@link PosterArtwork}</h2>
 *
 * <p>{@code PosterArtwork} vẽ ra một tấm bìa <b>chắc chắn có</b>: không cần mạng, không cần giấy
 * phép, mỗi sự kiện một dải màu riêng. Nó giải quyết bài toán "trang không được trống". Nhưng nó
 * không giải quyết được bài toán còn lại: người xem demo cần thấy hệ thống trông thế nào <b>khi đã
 * có ảnh thật</b> — bố cục thẻ sự kiện, dải nền mờ ở đầu trang chi tiết, dải tranh trên vé xuất ra,
 * tất cả đều được thiết kế cho ảnh chụp chứ không cho hình khối phẳng.
 *
 * <p>Nên hai đường cùng tồn tại: bảng này là đường thứ nhất, {@code PosterArtwork} là đường dự
 * phòng khi không tải được (xem {@link DemoPosterSeeder}).
 *
 * <h2>Giấy phép</h2>
 *
 * <p>Hai nguồn, cả hai đều dùng được cho mục đích thương mại mà không cần xin phép:
 *
 * <ul>
 *   <li>Sự kiện nòng cốt ({@link DemoData}): ảnh <b>Unsplash License</b>, ghi bằng mã ảnh.
 *   <li>Sự kiện mở rộng ({@link DemoDataExtra}): ảnh <b>CC0</b> của StockSnap, tìm qua Openverse
 *       ({@code api.openverse.org}, lọc {@code license=cc0}), ghi bằng URL đầy đủ.
 * </ul>
 *
 * <p>Không giấy phép nào buộc ghi nguồn, nhưng tên tác giả vẫn được ghi trong {@code credit} — một
 * mã ảnh trần trụi thì sáu tháng sau không ai truy được nó đến từ đâu.
 *
 * <p><b>Cố ý KHÔNG lấy poster của nghệ sĩ hay của sự kiện có thật.</b> Những ảnh ấy có bản quyền,
 * và một đồ án đem chúng đi trình bày là mang theo rủi ro không cần thiết — trong khi ảnh sân khấu,
 * ảnh khán giả ở đây phục vụ đúng cùng một mục đích trình bày.
 *
 * <h2>Vì sao tải về kho của mình chứ không nhúng thẳng URL</h2>
 *
 * <p>Ghi thẳng {@code images.unsplash.com} vào {@code poster_url} thì mỗi khách xem trang là một
 * lượt gọi ra host ngoài — host ấy đếm được IP của mọi người xem, còn mình thì phụ thuộc vào việc
 * họ còn phục vụ đường dẫn đó. Nó cũng bị {@code PosterUrlPolicy} từ chối khi
 * {@code MEDIA_ALLOW_EXTERNAL_URLS=false}. Nên byte được tải <b>một lần lúc dựng dữ liệu</b> rồi
 * nằm trong kho vật thể của hệ thống, giống hệt ảnh do ban tổ chức tải lên.
 *
 * <h2>Ghép ảnh với sự kiện theo họ thể loại, không theo từng khung hình</h2>
 *
 * <p>Nhạc phòng trà, jazz, acoustic nhận ảnh sân khấu gần; đại nhạc hội, EDM, rock nhận ảnh biển
 * khán giả; sân khấu nhận ảnh nhà hát; thể thao nhận ảnh sân vận động; hội thảo nhận ảnh diễn giả.
 * Không sự kiện nào dùng chung ảnh với sự kiện khác — nên trong báo cáo không có hai thẻ trông
 * giống nhau.
 */
final class DemoPosterPhotos {

    private DemoPosterPhotos() {}

    /**
     * Một tấm ảnh.
     *
     * @param id mã ảnh Unsplash, ví dụ {@code photo-1459749411175-04bf5292ceea}, HOẶC địa chỉ
     *     {@code https://} đầy đủ của một ảnh JPEG đã đúng cỡ (nguồn CC0)
     * @param credit tên tác giả, để truy nguồn về sau
     */
    record Photo(String id, String credit) {

        /**
         * Địa chỉ tải về.
         *
         * <p>Tham số cắt ảnh nằm ở phía Unsplash chứ không cắt lại bằng Java: ảnh gốc thường rộng
         * 4000px và nặng vài MB, mà mọi chỗ dùng trong hệ thống đều là khung 16:9 rộng tối đa
         * 1200px. Tải bản đã cắt về nghĩa là không phải xử lý ảnh trong JVM, và cũng không kéo về
         * 3,8 MB để rồi bỏ đi gần hết.
         */
        URI url() {
            if (id.startsWith("https://")) {
                return URI.create(id);
            }
            return URI.create("https://images.unsplash.com/%s?w=1200&h=675&fit=crop&q=75&fm=jpg".formatted(id));
        }
    }

    /** Kiểu nội dung của thứ {@link Photo#url()} trả về — do tham số {@code fm=jpg} quyết định. */
    static final String CONTENT_TYPE = "image/jpeg";

    private static final Map<String, Photo> BY_SLUG = Map.ofEntries(
            // --- Nhạc sống: sân khấu gần -----------------------------------------------------
            Map.entry("dem-jazz-cuoi-nam", new Photo("photo-1522158637959-30385a09e0da", "Rachel Coyne")),
            Map.entry("indie-night-song-huong", new Photo("photo-1563841930606-67e2bce48b78", "Muneeb S")),
            Map.entry(
                    "bolero-chuyen-tinh-khong-di-vang", new Photo("photo-1509824227185-9c5a01ceba0d", "Jordon Conner")),
            Map.entry("dem-nhac-trinh", new Photo("photo-1450044804117-534ccd6e6a3a", "Abigail Lynn")),
            Map.entry("acoustic-dem-ha-noi", new Photo("photo-1511671782779-c97d3d27a1d4", "israel palacio")),
            Map.entry("live-concert-thanh-pho", new Photo("photo-1470229722913-7c0e2dbbafd3", "Yvette de Wit")),
            Map.entry("dem-nhac-phong-tra-thang-muoi", new Photo("photo-1590721791974-d6c8ca43f6bc", "Kelvin Moquete")),
            Map.entry("live-concert-bao-giong", new Photo("photo-1493225457124-a3eb161ffa5f", "Austin Neill")),
            Map.entry("dem-nhac-trinh-mua-dong", new Photo("photo-1524368535928-5b5e00ddc76b", "Vishnu R Nair")),
            Map.entry("dem-nhac-acoustic-hai-phong", new Photo("photo-1540039155733-5bb30b53aa14", "ActionVance")),
            Map.entry("gala-cuoi-nam-phong-tra", new Photo("photo-1459749411175-04bf5292ceea", "Nainoa Shizuru")),

            // --- Nhạc sống: biển khán giả ----------------------------------------------------
            Map.entry("dai-nhac-hoi-mua-he", new Photo("photo-1501386761578-eac5c94b800a", "Nicholas Green")),
            Map.entry("edm-countdown-night", new Photo("photo-1520095972714-909e91b038e5", "Krists Luhaers")),
            Map.entry("dem-nhac-mua-thu", new Photo("photo-1472653816316-3ad6f10a6592", "Aranxa Esteve")),
            Map.entry("rock-fest-bien-dong", new Photo("photo-1619229725920-ac8b63b0631a", "Colin Lloyd")),
            Map.entry("rock-fest-mien-trung", new Photo("photo-1454908027598-28c44b1716c1", "Joey Thompson")),
            Map.entry("bigbang-my-dinh", new Photo("photo-1516450360452-9312f5e86fc7", "Aditya Chinchure")),

            // --- Sân khấu --------------------------------------------------------------------
            Map.entry("giao-huong-mua-dong", new Photo("photo-1503095396549-807759245b35", "Kyle Head")),
            Map.entry("kich-thieu-nhi-tam-cam", new Photo("photo-1610890690846-5149750c8634", "Paolo Chiabrando")),
            Map.entry("vo-kich-nguoi-tot", new Photo("photo-1571173069043-82a7a13cee9f", "antonio molinari")),
            Map.entry("cai-luong-tieng-trong-me-linh", new Photo("photo-1576544403918-c47d52572a9a", "Cyrus Crossan")),
            Map.entry("stand-up-comedy-cuoi-vo-bung", new Photo("photo-1651437524278-b37b83a6e6d3", "Muha Ajjan")),
            Map.entry("ballet-ho-thien-nga", new Photo("photo-1621873493371-9aea49f66b9b", "Wesley Pribadi")),
            Map.entry("hoa-nhac-mua-thu", new Photo("photo-1571689298871-7ab64cebbc5f", "Hulki Okan Tabak")),
            Map.entry("kich-noi-nguoi-o-lai", new Photo("photo-1690074430713-8d2516e65a63", "Don Starkey")),

            // --- Thể thao --------------------------------------------------------------------
            Map.entry("giao-huu-quoc-te", new Photo("photo-1522778119026-d647f0596c20", "Vienna Reyes")),
            Map.entry("esports-chung-ket-mua-xuan", new Photo("photo-1629217855633-79a6925d6c47", "Krzysztof Dubiel")),
            Map.entry("chung-ket-bong-ro-vba", new Photo("photo-1431324155629-1a6deb1dec8d", "Abigail Keenan")),
            Map.entry("marathon-da-nang", new Photo("photo-1599158150601-1417ebbaafdd", "dominik hofbauer")),
            Map.entry("derby-thanh-pho", new Photo("photo-1489944440615-453fc2b6a9a9", "Mario Klassen")),
            Map.entry("chung-ket-giai-bong-ro", new Photo("photo-1434648957308-5e6a859697e8", "Fancy Crave")),

            // --- Hội thảo --------------------------------------------------------------------
            Map.entry("workshop-nhiep-anh", new Photo("photo-1626125345510-4603468eedfb", "Terren Hurst")),
            Map.entry(
                    "dien-dan-khoi-nghiep-mien-trung",
                    new Photo("photo-1587825140708-dfaf72ae4b04", "Alexandre Pellaes")),
            Map.entry("hoi-thao-cong-nghe", new Photo("photo-1475721027785-f74eccf877e2", "Kane Reinholdtsen")),
            Map.entry("hoi-thao-ai-doanh-nghiep", new Photo("photo-1594122230689-45899d9e6f69", "Wan San Yip")),
            Map.entry("hoi-thao-cong-nghe-am-thanh", new Photo("photo-1582192730841-2a682d7375f9", "Product School")),

            // --- Sự kiện mở rộng (DemoDataExtra): ảnh CC0 của StockSnap ------------------------
            Map.entry(
                    "dem-dong-sai-gon-live-concert",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/IUJP9OI22I.jpg", "Anthony Delanoix")),
            Map.entry(
                    "ha-noi-winter-music-festival",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/FYXAZHCHGM.jpg", "donterase")),
            Map.entry(
                    "acoustic-night-tinh-ca-khong-ten",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/HP2GGWWPIN.jpg", "Negative Space")),
            Map.entry(
                    "dem-nen-tinh-khuc-trinh-cong-son",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/H8UBNZ7GK1.jpg", "Trinity Kubassek")),
            Map.entry(
                    "piano-concert-giai-dieu-hoat-hinh",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/Q4PMYILN33.jpg", "Olu Eletu")),
            Map.entry(
                    "ha-noi-indie-showcase-vol-7",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/CJIKPS1FVB.jpg", "Max D")),
            Map.entry(
                    "saigon-rap-night-underground-rising",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/4SRA1ZTKGU.jpg", "Alex Wong")),
            Map.entry(
                    "da-nang-summer-beach-festival",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/5FGWJW4Z5D.jpg", "Nainoa Shizuru")),
            Map.entry(
                    "hoa-nhac-jazz-swing-nha-hat-lon",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/N06ELOLAT9.jpg", "Vidsplay")),
            Map.entry(
                    "hoa-nhac-chao-nam-moi",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/ULXETLYBDM.jpg", "Ylanite Koppens")),
            Map.entry(
                    "mini-concert-ve-nha",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/4LZRZTD1MC.jpg", "John Price")),
            Map.entry(
                    "bolero-chuyen-tinh-mua-mua-hai-phong",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/GUXYNBTQ4Y.jpg", "Tim Savage")),
            Map.entry(
                    "live-concert-10-nam-mot-hanh-trinh",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/F66MXRQS1K.jpg", "Austin Neill")),
            Map.entry(
                    "acoustic-rooftop-song-han",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/X61WN91SJ7.jpg", "Wilfred Iven")),
            Map.entry(
                    "workshop-chatbot-ai-llm-rag",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/0KAT80KW5F.jpg", "Matthew Henry")),
            Map.entry(
                    "tech-talk-kien-truc-microservices",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/AWXC4NOFZN.jpg", "One Idea LLC")),
            Map.entry(
                    "workshop-ui-ux-figma",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/BUX1AZWHVI.jpg", "Messala Ciulla")),
            Map.entry(
                    "data-analytics-bootcamp-python-power-bi",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/U4TACBBYTL.jpg", "Altered Reality")),
            Map.entry(
                    "cloud-devops-summit-ha-noi",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/1CA9B8B930.jpg", "Daria Nepriakhina")),
            Map.entry(
                    "ai-summit-ai-tao-sinh-doanh-nghiep",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/7YVISD8ADQ.jpg", "Photo Mix")),
            Map.entry(
                    "workshop-prompt-engineering-van-phong",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/RRJH1KMRMW.jpg", "Direct Media")),
            Map.entry(
                    "mobile-dev-day-flutter-react-native",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/FYBWKNX0L2.jpg", "Toni Hukkanen")),
            Map.entry(
                    "workshop-an-ninh-mang-ctf",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/PN7RVGLUUD.jpg", "HD Wallpapers")),
            Map.entry(
                    "startup-pitching-night-da-nang",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/VQXYE2ZEHC.jpg", "Startup Stock Photos")),
            Map.entry(
                    "saigon-riverside-night-run",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/YYH82Y0CS7.jpg", "Austris Augusts")),
            Map.entry(
                    "hanoi-lakeside-marathon",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/9F84030A1E.jpg", "Skitter Photo")),
            Map.entry(
                    "da-nang-coastal-half-marathon",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/AMXMQQWNQJ.jpg", "Ken Cooper")),
            Map.entry(
                    "color-fun-run-phu-my-hung",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/GQ3TV02RS6.jpg", "Maxime Bhm")),
            Map.entry(
                    "ba-vi-jungle-trail",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/9XDH29XSFK.jpg", "Sebastian Unrau")),
            Map.entry(
                    "ho-tay-sunrise-run",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/0EEC17A076.jpg", "Dave Meier")),
            Map.entry(
                    "run-for-kids-chay-gay-quy-hoc-bong",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/8T9Y244TK8.jpg", "Jordan Whitt")),
            Map.entry(
                    "da-nang-dragon-bridge-night-run",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/02A196D1B8.jpg", "Dave Meier")),
            Map.entry(
                    "open-mic-comedy-thu-nam",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/IX7PKCRKDK.jpg", "Francisco Moreno")),
            Map.entry(
                    "improv-show-khong-kich-ban",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/VHI2O3X89E.jpg", "Lan Lanister")),
            Map.entry(
                    "kich-kinh-di-ngoi-nha-bi-an",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/CAFBCCFF6D.jpg", "Hide Obara")),
            Map.entry(
                    "hai-kich-me-chong-nang-dau",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/7TO5UMVM58.jpg", "Felix Mooneeram")),
            Map.entry(
                    "kich-thieu-nhi-nang-tien-ca",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/V39Y0V1IZA.jpg", "Diana Feil")),
            Map.entry(
                    "cuoi-xuyen-viet-da-nang",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/NBP6GJVR0M.jpg", "Yvette de Wit")),
            Map.entry(
                    "hai-kich-tet-chuyen-nha-ba-hai",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/GEACNW7J1L.jpg", "John-Mark Kuznietsov")),
            Map.entry(
                    "da-lat-highland-music-festival",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/PJ3XCKIFKU.jpg", "Redd Angelo")),
            Map.entry(
                    "hackathon-24h-ai-for-good",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/NT1Q3GZVFI.jpg", "Christina Morillo")),
            Map.entry(
                    "stand-up-comedy-chuyen-nguoi-di-lam",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/IQVHQYS3GL.jpg", "Maciej Korsan")),
            Map.entry(
                    "hai-doc-thoai-song-mot-minh-o-ha-noi",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/SYFRQ71FS5.jpg", "Maelle Ramsay")),
            Map.entry(
                    "kich-kinh-dien-hamlet",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/77AEAB7H81.jpg", "zachrie friesen")),
            Map.entry(
                    "kich-duong-dai-nhung-nguoi-o-lai",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/9YNG14PQJO.jpg", "Joe Watts")));

    /**
     * Ảnh của một sự kiện mẫu.
     *
     * <p>Rỗng là trường hợp <b>bình thường</b>, không phải lỗi: một sự kiện mẫu mới thêm vào
     * {@link DemoData} mà chưa chọn ảnh vẫn phải dựng được, và nó rơi về bìa tự vẽ.
     */
    static Optional<Photo> forSlug(String slug) {
        return Optional.ofNullable(BY_SLUG.get(slug));
    }

    /** Dùng cho phần kiểm: không sự kiện nào được dùng chung ảnh với sự kiện khác. */
    static Map<String, Photo> all() {
        return BY_SLUG;
    }
}
