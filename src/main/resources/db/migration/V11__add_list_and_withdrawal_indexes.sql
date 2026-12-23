-- 회원 탈퇴 시 구매자 정보를 지우는 UPDATE가 결제 테이블 전체를 읽고 잠그지 않게 함
CREATE INDEX idx_payment_member_id ON payment_entity (member_id);

-- 최신순 목록 조회의 정렬 비용 제거
CREATE INDEX idx_orders_create_date ON orders (create_date);
CREATE INDEX idx_orders_member_create_date ON orders (member_id, create_date);
CREATE INDEX idx_review_item_create_date ON review (item_id, create_date);
