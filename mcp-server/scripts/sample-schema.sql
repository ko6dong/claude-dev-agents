-- 스모크 테스트용 가짜 도서관 스키마. 실제 데이터가 아니다.
CREATE TABLE book (
    id          bigserial    PRIMARY KEY,
    isbn        varchar(13)  NOT NULL UNIQUE,
    title       varchar(200) NOT NULL,
    author      varchar(100),
    published   date,
    created_at  timestamptz  NOT NULL DEFAULT now()
);
COMMENT ON TABLE book IS '도서';
COMMENT ON COLUMN book.isbn IS 'ISBN-13';
COMMENT ON COLUMN book.title IS '제목';
CREATE INDEX idx_book_author ON book (author);

CREATE TABLE rental (
    id          bigserial   PRIMARY KEY,
    book_id     bigint      NOT NULL REFERENCES book (id),
    member_name varchar(50) NOT NULL,
    rented_at   timestamptz NOT NULL DEFAULT now(),
    returned_at timestamptz
);
COMMENT ON TABLE rental IS '대출 이력';
COMMENT ON COLUMN rental.returned_at IS '반납 시각 (NULL 이면 대출 중)';
CREATE INDEX idx_rental_book_id ON rental (book_id);
CREATE INDEX idx_rental_open ON rental (rented_at) WHERE returned_at IS NULL;

INSERT INTO book (isbn, title, author, published)
SELECT lpad(g::text, 13, '0'), '책 ' || g, '저자 ' || (g % 50), DATE '2000-01-01' + g
  FROM generate_series(1, 2000) g;
INSERT INTO rental (book_id, member_name, rented_at, returned_at)
SELECT (g % 2000) + 1, '회원 ' || (g % 300), now() - (g || ' hours')::interval,
       CASE WHEN g % 10 = 0 THEN NULL ELSE now() - (g || ' minutes')::interval END
  FROM generate_series(1, 5000) g;
ANALYZE book;
ANALYZE rental;

-- 읽기 전용 계정 예시: SELECT/USAGE 권한만 준다.
CREATE ROLE dev_reader LOGIN PASSWORD 'devpass';
GRANT CONNECT ON DATABASE library TO dev_reader;
GRANT USAGE ON SCHEMA public TO dev_reader;
GRANT SELECT ON ALL TABLES IN SCHEMA public TO dev_reader;
