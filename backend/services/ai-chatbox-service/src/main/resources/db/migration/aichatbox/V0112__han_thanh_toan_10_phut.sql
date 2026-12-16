-- Hạn thanh toán của ordering đổi từ 15 phút xuống 10 phút (payment-window).
--
-- KnowledgeSeeder chỉ nạp đoạn tri thức nền còn THIẾU theo tiêu đề, nên đoạn cũ "Bạn có 15 phút để
-- chuyển khoản" đã nạp sẽ ở lại mãi và trợ lý tiếp tục trả lời 15 phút. Xoá đúng đoạn đó; lần khởi
-- động này seeder thấy thiếu tiêu đề và nạp lại nội dung mới từ StarterKnowledge.
--
-- Chỉ xoá khi nội dung còn là bản nền cũ: đoạn đội vận hành đã tự sửa thì không đụng tới.
delete from event_knowledge_embeddings
where event_id is null
  and title = 'Hạn thanh toán sau khi đặt đơn'
  and content like '%Bạn có 15 phút để chuyển khoản%';
