package com.householdbudget.app.domain.autoentry

import com.householdbudget.app.domain.autoentry.Direction.IN
import com.householdbudget.app.domain.autoentry.Direction.OUT
import com.householdbudget.app.domain.autoentry.Direction.REFUND
import com.householdbudget.app.domain.autoentry.Direction.UNKNOWN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NotificationParsersTest {

    private fun p(title: String, body: String, pkg: String = "com.fake.bank") = NotificationParsers.parse(pkg, title, body)

    @Test fun cardApproval_multiLine() =
        assertEquals(ParsedNotification(12000, OUT, "별다방 강남점"), p("가짜카드", "승인 12,000원\n별다방 강남점\n11/18 12:34 잔액 345,000원"))

    @Test fun balanceBeforeAmount_isSkipped() =
        assertEquals(ParsedNotification(3300, OUT, "가나다마트"), p("가짜은행", "잔액 345,000원 | 출금 3,300원 | 가나다마트"))

    @Test fun onlyBalance_returnsNull() = assertNull(p("가짜은행", "잔액 10,000원 안내"))

    @Test fun genericDeposit() =
        assertEquals(ParsedNotification(50000, IN, "김가짜"), p("입금 50,000원", "김가짜 | 생활비통장(1234)"))

    @Test fun refund_winsOverPaymentKeyword() =
        assertEquals(ParsedNotification(8900, REFUND, "테스트상점"), p("가짜카드", "결제 취소 8,900원\n테스트상점"))

    @Test fun amountWithoutDirection_isUnknown() =
        assertEquals(ParsedNotification(7000, UNKNOWN, "테스트상점"), p("가짜은행", "7,000원 테스트상점"))

    @Test fun accountNameWithChulgeum_doesNotMeanOut() =
        assertEquals(ParsedNotification(5000, UNKNOWN, "김가짜"), p("가짜은행", "5,000원 김가짜 입출금통장(1234)"))

    @Test fun izakaya_isNotIncoming() =
        assertEquals(ParsedNotification(35000, OUT, "가짜이자카야"), p("가짜카드", "승인 35,000원\n가짜이자카야"))

    @Test fun maskedCardToken_isRemovedFromMerchant() =
        assertEquals(ParsedNotification(4500, OUT, "테스트커피"), p("가짜카드", "가짜카드(1*3*) 승인 4,500원 일시불\n테스트커피"))

    @Test fun chargeKeepsPayName() =
        assertEquals(ParsedNotification(10000, OUT, "네이버페이"), p("출금 10,000원", "네이버페이 충전 | 가짜통장(1234)"))

    @Test fun pipeWithoutSpaces_keepsMerchant() =
        assertEquals(ParsedNotification(3300, OUT, "가나다마트"), p("가짜은행", "출금 3,300원|가나다마트|가짜통장(1234)"))

    @Test fun noAmount_returnsNull() = assertNull(p("로그인 알림", "새 기기에서 로그인했어요"))

    @Test fun ad_returnsNull() = assertNull(p("(광고) 가짜카드", "지금 결제하면 5,000원 할인\n수신거부: 설정 > 알림"))

    @Test fun emptyBody_givesEmptyMerchant() = assertEquals(ParsedNotification(3000, OUT, ""), p("출금 3,000원", ""))

    @Test fun kbankDeposit_oneWon() =
        assertEquals(ParsedNotification(1, IN, "김가짜"), p("입금 1원", "김가짜 | 가짜통장(1234)", NotificationParsers.KBANK_PACKAGE))

    @Test fun kbankDeposit_withoutPipe_fallsBackToGeneric() =
        assertEquals(ParsedNotification(2000, IN, "김가짜"), p("입금 2,000원", "김가짜", NotificationParsers.KBANK_PACKAGE))

    @Test fun groupAccountDepositInTitle_isExcluded() =
        assertNull(p("모임통장 입금", "김가짜\n30,000원"))

    @Test fun groupAccountDepositInBody_isExcluded() =
        assertNull(p("30,000원 입금", "김가짜 | 모임 계좌(1234)"))

    @Test fun groupAccountRewards_withoutDepositKeyword_areExcluded() {
        listOf(
            "모임통장 이자" to "35원",
            "은행 알림" to "모임통장에 이자가 35원 들어왔어요",
            "이자 지급 35원" to "모임통장(1234)",
            "모임통장에서 이자 지급 35원" to "",
            "모임 계좌 캐시백 적립" to "350원",
        ).forEach { (title, body) -> assertNull("$title / $body", p(title, body)) }
    }

    @Test fun groupAccountPaymentWithCashback_isStillParsed() =
        assertEquals(ParsedNotification(4500, OUT, "가짜커피"), p("모임통장(1234)", "가짜커피 4,500원 결제\n캐시백 지급 45원"))

    @Test fun groupAccountWithdrawal_isStillParsed() =
        assertEquals(ParsedNotification(30000, OUT, "가짜택시"), p("출금 30,000원", "가짜택시 | 모임통장(1234)"))

    @Test fun personalDepositFromGroupAccount_isStillParsed() =
        assertEquals(IN, p("입금 30,000원", "모임통장에서 내 계좌로 보냈어요")?.direction)

    @Test fun personalDepositWithGroupAccountAsLabeledSender_isStillParsed() {
        val deposit = p("입금 30,000원", "보낸 분: 모임통장 | 입금 계좌: 생활통장")
        assertEquals(30000L, deposit?.amountMinor)
        assertEquals(IN, deposit?.direction)
    }

    @Test fun groupAccountAsReceivingAccount_isExcludedEvenWithSenderLabel() =
        assertNull(p("입금 30,000원", "보낸 분: 김가짜 | 입금 계좌: 모임통장"))

    @Test fun kbankDepositWithGroupAccountAsSender_isStillParsed() =
        assertEquals(
            ParsedNotification(30000, IN, "모임통장"),
            p("입금 30,000원", "모임통장 | 생활통장(1234)", NotificationParsers.KBANK_PACKAGE),
        )

    @Test fun cardApprovalWithCashback_isOut() =
        assertEquals(OUT, p("가짜카드", "체크카드 승인 4,500원 가짜커피 캐시백 45원")?.direction)

    @Test fun cashbackDeposit_isIn() =
        assertEquals(ParsedNotification(45, IN, "가짜카드 캐시백"), p("가짜은행", "입금 45원 | 가짜카드 캐시백"))

    @Test fun hugeBodyWithoutAmount_returnsNull() = assertNull(p("가짜은행", "가".repeat(100_000)))

    private fun merchant(body: String) = p("가짜카드", "승인 4,500원\n$body\n11/18 12:34 누적 45,000원")?.merchant

    @Test fun labelledMerchant_usesValueAfterLabel() {
        listOf(
            "가맹점명: 가짜커피", "가맹점명:가짜커피", "가맹점 명 : 가짜커피", "가맹점명：가짜커피", "가맹점: 가짜커피.",
            "사용처: 가짜커피", "이용가맹점 가짜커피", "이용가맹점: 가짜커피", "상호: 가짜커피", "상호명 : 가짜커피",
            "결제처: 가짜커피", "가맹점명 가짜커피", "가맹점명:\n가짜커피", "가맹점 명 ：\n가짜커피",
            "[가짜카드 체크] 가짜카드사용 | 가맹점명: 가짜커피",
        ).forEach { assertEquals(it, "가짜커피", merchant(it)) }
    }

    @Test fun labelledMerchant_keepsSpacesInValue() =
        assertEquals("가짜커피 강남점", merchant("가맹점명: 가짜커피 강남점"))

    @Test fun labelledMerchant_beatsLongerPiece() =
        assertEquals(ParsedNotification(4500, OUT, "가짜커피"), p("가짜카드", "승인 4,500원\n아주 긴 카드 상품 이름 가짜플래티넘\n결제처: 가짜커피"))

    @Test fun emptyLabel_fallsBackAndLabelIsNeverMerchant() {
        assertEquals("별다방 강남점", p("가짜카드", "승인 12,000원\n별다방 강남점\n가맹점명:")?.merchant)
        assertEquals("", p("가짜카드", "승인 12,000원\n가맹점명 :")?.merchant)
    }

    @Test fun labelWordInsideName_isNotALabel() =
        assertEquals("가짜상호저축", p("가짜은행", "출금 3,000원 | 가짜상호저축")?.merchant)

    // 케이뱅크 승인 알림: "출금가능액" 잔액 줄에서 "출금"만 지워져 "가능액"이 상호명이 되던 버그.
    @Test fun withdrawableBalanceLabel_isNotAMerchant() =
        assertEquals("", p("케이뱅크", "승인 14,300원\n출금가능액 18,501원", NotificationParsers.KBANK_PACKAGE)?.merchant)

    @Test fun companyMarks_areRemovedFromMerchant() {
        listOf("(주)가짜상점", "㈜가짜상점", "가짜상점(주)", "주식회사 가짜상점", "(주) 가짜상점", "가짜상점 주식회사").forEach { name ->
            assertEquals(name, "가짜상점", p("가짜카드", "승인 12,000원\n$name\n11/18 12:34")?.merchant)
        }
    }

    @Test fun companyMarks_inSentenceName_areRemoved() =
        assertEquals("가짜택시", p("토스 결제 완료", "21,379원 | 국민카드 \n(주)가짜택시에서 121 포인트 사용했어요.")?.merchant)

    // 메모용 이름(displayName)만 브랜드로 줄고, 비교 키의 재료인 merchant는 지점 이름을 그대로 둔다.
    @Test fun brandBranch_displayNameIsBrand_merchantKeepsBranch() {
        val r = p("가짜카드", "승인 3,300원\n씨유창원대원룸점\n11/18 12:34")!!
        assertEquals("씨유창원대원룸점", r.merchant)
        assertEquals("CU", r.displayName)
    }

    @Test fun corporateBrandName_displayNameIsBrand() {
        val r = p("가짜카드", "승인 3,300원\n(주)코리아세븐 창원\n11/18 12:34")!!
        assertEquals("코리아세븐 창원", r.merchant)
        assertEquals("세븐일레븐", r.displayName)
    }

    @Test fun unknownMerchant_displayNameEqualsMerchant() {
        val r = p("가짜카드", "승인 3,300원\n가짜식당\n11/18 12:34")!!
        assertEquals("가짜식당", r.displayName)
    }

    @Test fun withdrawableBalanceLabel_keepsRealMerchant() =
        assertEquals("가짜식당", p("케이뱅크", "승인 14,300원\n가짜식당\n출금가능액 18,501원", NotificationParsers.KBANK_PACKAGE)?.merchant)
}
