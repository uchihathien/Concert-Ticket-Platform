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
            Map.entry("hoi-thao-fintech-2026", new Photo("photo-1540575467063-178a50c2df87", "Headway")),
            Map.entry("workshop-nhiep-anh", new Photo("photo-1626125345510-4603468eedfb", "Terren Hurst")),
            Map.entry(
                    "dien-dan-khoi-nghiep-mien-trung",
                    new Photo("photo-1587825140708-dfaf72ae4b04", "Alexandre Pellaes")),
            Map.entry("hoi-thao-cong-nghe", new Photo("photo-1475721027785-f74eccf877e2", "Kane Reinholdtsen")),
            Map.entry("hoi-thao-ai-doanh-nghiep", new Photo("photo-1594122230689-45899d9e6f69", "Wan San Yip")),
            Map.entry("hoi-thao-cong-nghe-am-thanh", new Photo("photo-1582192730841-2a682d7375f9", "Product School")),

            // --- Sự kiện mở rộng (DemoDataExtra): ảnh CC0 của StockSnap ------------------------
            Map.entry(
                    "dem-nhac-sai-gon-xua",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/7OC4YX7S20.jpg", "Austin Neill")),
            Map.entry(
                    "jazz-ben-song-sai-gon",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/4LZRZTD1MC.jpg", "John Price")),
            Map.entry(
                    "lien-hoan-nhac-indie-da-lat",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/CJIKPS1FVB.jpg", "Max D")),
            Map.entry(
                    "dem-nhac-bien-nha-trang",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/5FGWJW4Z5D.jpg", "Nainoa Shizuru")),
            Map.entry(
                    "acoustic-pho-co",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/HP2GGWWPIN.jpg", "Negative Space")),
            Map.entry(
                    "rock-the-capital",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/FYXAZHCHGM.jpg", "donterase")),
            Map.entry(
                    "dem-tinh-ca-mua-dong",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/GUXYNBTQ4Y.jpg", "Tim Savage")),
            Map.entry(
                    "bolero-que-huong",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/H8UBNZ7GK1.jpg", "Trinity Kubassek")),
            Map.entry(
                    "edm-summer-wave",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/L695JG265J.jpg", "Paweł Bukowski")),
            Map.entry(
                    "dem-nhac-trinh-hue",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/PJ3XCKIFKU.jpg", "Redd Angelo")),
            Map.entry(
                    "hip-hop-block-party",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/4SRA1ZTKGU.jpg", "Alex Wong")),
            Map.entry(
                    "dem-nhac-cach-mang",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/DDLS80OTCE.jpg", "Louis Smith")),
            Map.entry(
                    "kpop-cover-festival",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/DR5H11CU28.jpg", "Revac Film's&Photography")),
            Map.entry(
                    "dem-nhac-dan-toc",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/ELW9FK5JKL.jpg", "Brad Stallcup")),
            Map.entry(
                    "dem-nhac-quy-nhon",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/FZE048NY32.jpg", "Olu Eletu")),
            Map.entry(
                    "liveshow-mot-thoi-de-nho",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/SYFRQ71FS5.jpg", "Maelle Ramsay")),
            Map.entry(
                    "dem-piano-chopin",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/Q4PMYILN33.jpg", "Olu Eletu")),
            Map.entry(
                    "dem-nhac-xuan-da-nang",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/5XNWIOANT7.jpg", "Bailey Zindel")),
            Map.entry(
                    "acoustic-can-tho",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/X61WN91SJ7.jpg", "Wilfred Iven")),
            Map.entry(
                    "dem-nhac-giang-sinh",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/D14AE6DFF7.jpg", "Daniel Ebersole")),
            Map.entry(
                    "countdown-ha-noi",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/5GPP7A6LVW.jpg", "Freestocks.org")),
            Map.entry(
                    "dem-nhac-van-cao",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/F66MXRQS1K.jpg", "Austin Neill")),
            Map.entry(
                    "blues-night-sai-gon",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/4CNNMKE9IQ.jpg", "Burst")),
            Map.entry(
                    "dem-nhac-hai-phong-hoa-phuong",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/TRH6XJQVOT.jpg", "Freestocks.org")),
            Map.entry(
                    "opera-gala-dem-y",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/2N1F7GGNYX.jpg", "Jazmin Quaynor")),
            Map.entry(
                    "rap-viet-ngoai-troi",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/IHNJQ2HEXD.jpg", "Pablo Heimplatz")),
            Map.entry(
                    "dem-nhac-lofi",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/4H8FT5VT7K.jpg", "abednego ago")),
            Map.entry(
                    "nhac-hoi-sinh-vien",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/N06ELOLAT9.jpg", "Vidsplay")),
            Map.entry(
                    "dem-nhac-tru-tinh-vung-tau",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/J45DTZD2VJ.jpg", "Samuel Zeller")),
            Map.entry(
                    "hoa-nhac-mua-he",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/T01FUNAN7Q.jpg", "Dan Gold")),
            Map.entry(
                    "liveshow-chuyen-tinh-mua",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/RRYLK7QSIX.jpg", "Burst")),
            Map.entry(
                    "dem-nhac-cello",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/P7JJ4LKNK8.jpg", "Marc-Antoine Dépelteau")),
            Map.entry(
                    "dem-nhac-nha-trang-tinh-ca",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/1ZNLM71V1J.jpg", "Jazmin Quaynor")),
            Map.entry(
                    "dem-nhac-da-qua",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/F01WSFHEJY.jpg", "Julian Lozano")),
            Map.entry(
                    "rock-mien-tay",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/191P2Z8N6I.jpg", "Jesse Darland")),
            Map.entry(
                    "kich-hon-truong-ba",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/GEACNW7J1L.jpg", "John-Mark Kuznietsov")),
            Map.entry(
                    "nhac-kich-co-be-ban-diem",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/AWAFB2ZLMS.jpg", "Yvette de Wit")),
            Map.entry(
                    "ballet-ke-hat-de",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/ASJXV7ALQ5.jpg", "Sarah Cervantes")),
            Map.entry(
                    "cai-luong-doi-co-luu",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/54M8Z4V4JG.jpg", "Trinity Kubassek")),
            Map.entry(
                    "hai-doc-thoai-cuoi-cung-noi",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/NBP6GJVR0M.jpg", "Yvette de Wit")),
            Map.entry(
                    "kich-mua-ha-mat-ngot",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/9MS3AC9IKD.jpg", "Arkady Lifshits")),
            Map.entry(
                    "mua-roi-nuoc-thang-long",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/BDAA7E17BE.jpg", "Skitter Photo")),
            Map.entry(
                    "nhac-kich-chuyen-tinh-hue",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/EIKPXSLYVW.jpg", "Jorge Gordo")),
            Map.entry(
                    "ao-thuat-dem-ky-dieu",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/MADXMSJEMS.jpg", "Piotr Lohunko")),
            Map.entry(
                    "tuong-son-hau", new Photo("https://cdn.stocksnap.io/img-thumbs/960w/GTAS4782ZK.jpg", "Kyle Wong")),
            Map.entry(
                    "kich-thanh-xuan-cua-chung-ta",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/XEMWBG2G9Q.jpg", "Joshua Davis")),
            Map.entry(
                    "mua-duong-dai-giao-mua",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/77AEAB7H81.jpg", "zachrie friesen")),
            Map.entry(
                    "cheo-quan-am-thi-kinh",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/AW7UDN95FM.jpg", "Austin Neill")),
            Map.entry(
                    "xiec-mat-troi",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/OT2H160UOU.jpg", "Ciocan Ciprian")),
            Map.entry(
                    "kich-ngoai-khung-cua",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/9YNG14PQJO.jpg", "Joe Watts")),
            Map.entry(
                    "nhac-kich-giac-mo-sai-gon",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/DAG6WC6O73.jpg", "Tim Gouw")),
            Map.entry(
                    "hai-tet-cuoi-nam",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/GQ3TV02RS6.jpg", "Maxime Bhm")),
            Map.entry(
                    "kich-thieu-nhi-cay-khe",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/8T9Y244TK8.jpg", "Jordan Whitt")),
            Map.entry(
                    "dan-ca-quan-ho",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/4CVQFLHTMH.jpg", "Nathalie E. Julien")),
            Map.entry(
                    "ballet-ho-thien-nga-da-nang",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/V39Y0V1IZA.jpg", "Diana Feil")),
            Map.entry(
                    "dien-anh-hoa-nhac-phim",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/ULXETLYBDM.jpg", "Ylanite Koppens")),
            Map.entry(
                    "kich-da-dien-cu",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/HX6YSHGXRB.jpg", "Camille Kimberly")),
            Map.entry(
                    "giai-bong-da-cup-mua-xuan",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/BB76EYQM84.jpg", "Aaron Burden")),
            Map.entry(
                    "bong-chuyen-nu-quoc-te",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/5FKA3VHPRW.jpg", "Abigail Keenan")),
            Map.entry(
                    "giai-chay-dem-sai-gon",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/YYH82Y0CS7.jpg", "Austris Augusts")),
            Map.entry(
                    "muay-thai-dem-chien-binh",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/PPBG50NAWP.jpg", "Flo Maderebner")),
            Map.entry(
                    "bong-ro-all-star",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/XREEJO0CPH.jpg", "Matt Moloney")),
            Map.entry(
                    "esports-lien-quan-chung-ket",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/UXVE8KR1TN.jpg", "Humphrey Muleba")),
            Map.entry(
                    "marathon-ha-noi-mua-thu",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/02A196D1B8.jpg", "Dave Meier")),
            Map.entry(
                    "bong-da-u23-giao-huu",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/POIHJNTKDB.jpg", "Mitch Rosen")),
            Map.entry(
                    "quan-vot-giai-mo-rong",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/8ODE0WIMD9.jpg", "Krzysztof Puszczyński")),
            Map.entry(
                    "dua-thuyen-song-han",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/UTWDAS5W27.jpg", "PICSELI")),
            Map.entry(
                    "vo-thuat-co-truyen",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/7683881689.jpg", "Skitter Photo")),
            Map.entry(
                    "bong-da-derby-thu-do",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/ZIS75NJPCB.jpg", "Abigail Keenan")),
            Map.entry(
                    "lu-hanh-dap-xe-da-lat",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/3D75CDE93A.jpg", "Dave Meier")),
            Map.entry(
                    "bong-chuyen-bai-bien",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/CCEUELWDKW.jpg", "Burst")),
            Map.entry(
                    "giai-chay-vung-tau",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/9F84030A1E.jpg", "Skitter Photo")),
            Map.entry(
                    "bida-giai-vo-dich",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/KA4U9AQ17G.jpg", "asim alnamat")),
            Map.entry(
                    "hoi-thao-startup-sai-gon",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/VQXYE2ZEHC.jpg", "Startup Stock Photos")),
            Map.entry(
                    "hoi-thao-marketing-so",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/VKYWD8XTYJ.jpg", "Words as Pictures")),
            Map.entry(
                    "workshop-viet-cv",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/J5LXKNDREC.jpg", "Kristin Hardwick")),
            Map.entry(
                    "hoi-thao-tri-tue-nhan-tao",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/Y01VDYAX63.jpg", "Helloquence")),
            Map.entry(
                    "hoi-thao-tai-chinh-ca-nhan",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/JONMP7TPGK.jpg", "Wilfred Iven")),
            Map.entry(
                    "trien-lam-anh-di-san",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/KLYLIW8AZY.jpg", "Pawel Kadysz")),
            Map.entry(
                    "hoi-thao-y-te-so",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/KN1OCKC4Y2.jpg", "Direct Media")),
            Map.entry(
                    "workshop-pha-che-ca-phe",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/V7HJ1MBGUP.jpg", "Burst")),
            Map.entry(
                    "hoi-thao-du-lich-ben-vung",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/VZBJUVPO25.jpg", "Elliott Chau")),
            Map.entry(
                    "hoi-thao-lap-trinh-web",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/1STVFMTBJY.jpg", "One Idea LLC")),
            Map.entry(
                    "workshop-ve-mau-nuoc",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/2RY71UDSXO.jpg", "Miguel �. Padri��n")),
            Map.entry(
                    "hoi-thao-nong-nghiep-cong-nghe-cao",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/GOWNUQS3L9.jpg", "World Wildlife")),
            Map.entry(
                    "hoi-thao-ky-nang-thuyet-trinh",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/1CA9B8B930.jpg", "Daria Nepriakhina")),
            Map.entry(
                    "hoi-thao-bat-dong-san",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/OLL4BSGLBE.jpg", "Artsy Crafty")),
            Map.entry(
                    "hoi-thao-giao-duc-stem",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/WUBMLJRYEK.jpg", "Alex Knight")),
            Map.entry(
                    "hoi-thao-an-ninh-mang",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/FSPLFPQBCZ.jpg", "Negative Space")),
            Map.entry(
                    "hoi-thao-sach-va-doc",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/S059QDGBOG.jpg", "Krzysztof Puszczyński")),
            Map.entry(
                    "le-hoi-am-thuc-duong-pho",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/34QDSDEHXG.jpg", "Toa Heftiba")),
            Map.entry(
                    "hoi-cho-tet-handmade",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/6247D5B0BB.jpg", "Pavan Trikutam")),
            Map.entry(
                    "le-hoi-den-long",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/OHITA92814.jpg", "kazu end")),
            Map.entry(
                    "festival-hoa-da-lat",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/R5A1SRFKG9.jpg", "Macro Mama")),
            Map.entry(
                    "trai-nghiem-thuc-te-ao",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/PFHFKXTMYD.jpg", "Bruce Mars")),
            Map.entry(
                    "dem-hoi-trang-ram",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/1VZO8DDCHZ.jpg", "Humphrey Muleba")),
            Map.entry(
                    "cho-phien-cuoi-tuan",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/VBQSBXBAO8.jpg", "Agnieszka Walędziak")),
            Map.entry(
                    "le-hoi-bia-thu-cong",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/ZXWXE8FAJN.jpg", "Wil Stewart")),
            Map.entry(
                    "trien-lam-xe-co",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/7S5XVTZ2OU.jpg", "Kace Rodriguez")),
            Map.entry(
                    "dem-thien-van",
                    new Photo("https://cdn.stocksnap.io/img-thumbs/960w/3O51V5Q49Q.jpg", "Wil Stewart")));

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
