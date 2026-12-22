package com.visitlog.api.ai;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The fixed keyword set used to tag visits and to interpret search text. {@link #code()} is the stored and API value.
 * Synonyms are lower-case Korean/English fragments matched against search text before asking the model.
 */
public enum Keyword {
    RESTAURANT("restaurant", "맛집", List.of("맛집", "식당", "밥", "음식", "레스토랑", "한식", "양식", "중식", "일식", "고기", "국밥", "파스타", "restaurant", "food")),
    CAFE("cafe", "카페", List.of("카페", "커피", "라떼", "아메리카노", "cafe", "coffee")),
    DESSERT("dessert", "디저트", List.of("디저트", "케이크", "빵", "베이커리", "빙수", "아이스크림", "dessert", "bakery")),
    BAR("bar", "술집", List.of("술집", "술", "맥주", "와인", "칵테일", "포차", "이자카야", "바", "bar", "pub")),
    SEA("sea", "바다", List.of("바다", "해변", "해수욕장", "해안", "항구", "sea", "beach")),
    MOUNTAIN("mountain", "산", List.of("산", "등산", "정상", "봉우리", "mountain", "hiking")),
    NATURE("nature", "공원·자연", List.of("공원", "자연", "숲", "호수", "꽃", "정원", "강", "nature", "park")),
    NIGHT_VIEW("night_view", "야경", List.of("야경", "밤", "노을", "전망", "night")),
    EXHIBITION("exhibition", "전시·박물관", List.of("전시", "박물관", "미술관", "갤러리", "museum", "gallery", "exhibition")),
    HERITAGE("heritage", "역사·문화", List.of("역사", "문화", "궁", "고궁", "사찰", "절", "한옥", "유적", "heritage", "temple")),
    STREET("street", "거리·골목", List.of("거리", "골목", "산책", "동네", "street")),
    SHOPPING("shopping", "쇼핑", List.of("쇼핑", "시장", "백화점", "아울렛", "편집숍", "shopping", "market")),
    PERFORMANCE("performance", "공연·축제", List.of("공연", "축제", "콘서트", "뮤지컬", "페스티벌", "concert", "festival")),
    ACTIVITY("activity", "액티비티", List.of("액티비티", "체험", "놀이공원", "서핑", "캠핑", "스포츠", "activity")),
    STAY("stay", "숙소", List.of("숙소", "호텔", "펜션", "리조트", "게스트하우스", "캠핑장", "hotel", "stay")),
    PET("pet", "반려동물", List.of("반려동물", "강아지", "고양이", "애견", "펫", "pet", "dog", "cat"));

    /** A visit carries at most this many keywords. */
    public static final int MAX_PER_VISIT = 3;

    private final String code;
    private final String label;
    private final List<String> synonyms;

    Keyword(String code, String label, List<String> synonyms) {
        this.code = code;
        this.label = label;
        this.synonyms = synonyms;
    }

    public String code() {
        return code;
    }

    public String label() {
        return label;
    }

    public List<String> synonyms() {
        return synonyms;
    }

    public static Optional<Keyword> fromCode(String code) {
        if (code == null) {
            return Optional.empty();
        }
        String normalized = code.strip().toLowerCase(Locale.ROOT);
        return Arrays.stream(values()).filter(k -> k.code.equals(normalized)).findFirst();
    }

    public static List<String> codes() {
        return Arrays.stream(values()).map(Keyword::code).toList();
    }
}
