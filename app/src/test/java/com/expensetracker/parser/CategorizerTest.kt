package com.autoexpensetracker.parser

import com.autoexpensetracker.Checks
import org.junit.Test
import com.autoexpensetracker.data.Category
import com.autoexpensetracker.data.Category.*
import com.autoexpensetracker.parser.Categorizer
private fun cat(m: String?, t: String = "") = Categorizer.categorize(m, t)

class CategorizerTest {
    private val checks = Checks()
    private fun check(n: String, ok: Boolean) = checks.check(n, ok)

    @Test
    fun allChecks() {
    // known merchants still work
    check("swiggy", cat("Swiggy") == FOOD)
    check("zomato upper", cat("ZOMATO LTD") == FOOD)
    check("foodpanda compound", cat("Foodpanda") == FOOD)
    check("restaurants substring", cat("Annapurna Restaurants Pvt") == FOOD)
    check("cafe word", cat("Cafe Coffee Day") == FOOD)
    check("bigbasket", cat("BigBasket") == GROCERIES)
    check("jiomart is groceries", cat("JioMart") == GROCERIES)
    check("amazon", cat("Amazon Pay") == SHOPPING)
    check("airtel", cat("Airtel Payments Bank") == BILLS)
    check("jio word", cat("Reliance Jio") == BILLS)
    check("jiofiber", cat("JioFiber") == BILLS)
    check("vi telco word", cat("Vi Prepaid Recharge") == BILLS)
    check("vi alone", cat("Vi") == BILLS)
    check("emi word", cat("HDFC EMI") == BILLS)
    check("netflix", cat("Netflix") == ENTERTAINMENT)
    check("ola cabs", cat("Ola Cabs") == TRAVEL)
    check("uber", cat("Uber India") == TRAVEL)
    check("irctc", cat("IRCTC") == TRAVEL)
    check("apollo pharmacy", cat("Apollo Pharmacy") == HEALTH)
    check("1mg", cat("1mg Technologies") == HEALTH)
    // people and words that used to be mislabelled
    check("Ravi Kumar is a person, not bills", cat("Ravi Kumar", "Rs 500 sent to Ravi Kumar via UPI") == TRANSFER)
    check("Devi Prasad is a person, not bills", cat("Devi Prasad") == TRANSFER)
    check("Dinesh Kumar is a person, not food", cat("Dinesh Kumar") == TRANSFER)
    check("Coca-Cola not travel", cat("Coca-Cola Stall") == OTHER)
    check("Small not shopping", cat("Small Finance Dept") == OTHER)
    check("Lola Sharma is a person, not travel", cat("Lola Sharma") == TRANSFER)
    check("Nikita not toll/ola", cat("Nikita") == OTHER)
    // the Transfer problem
    check("a tea stall is food, even with a surname", cat("Sharma Tea Stall", "Rs.40 debited a/c XX12 and credited to sharma@ybl via UPI") == FOOD)
    check("unknown upi merchant is Other", cat("Zyxel Labs Zone", "Rs.40 debited a/c XX12 and credited to zx@ybl via UPI") == OTHER)
    check("sent to generic is Other", cat(null, "Rs.340 sent to JOHN via UPI Ref 123") == OTHER)
    check("received from generic is Other", cat(null, "Rs.340 received from JOHN via UPI") == OTHER)
    check("bare upi word is Other", cat(null, "UPI txn Rs 90") == OTHER)
    check("neft is transfer", cat(null, "Rs 50000 NEFT to ACME") == TRANSFER)
    check("imps is transfer", cat(null, "IMPS Rs 2000 debited") == TRANSFER)
    check("rtgs is transfer", cat(null, "RTGS credit of Rs 300000") == TRANSFER)
    check("fund transfer", cat(null, "Fund Transfer of Rs 10000") == TRANSFER)
    check("own account", cat(null, "Rs 1000 to own account") == TRANSFER)
    check("transfer in merchant", cat("Self Transfer") == TRANSFER)
    // priority and fallback behaviour unchanged
    check("merchant beats text", cat("Swiggy", "Rs 500 NEFT") == FOOD)
    check("text fallback finds brand", cat(null, "Rs 200 spent at SWIGGY via UPI") == FOOD)
    check("null merchant empty text", cat(null, "") == OTHER)
    check("whole word at start/end", cat("kfc") == FOOD && cat("order kfc") == FOOD && cat("kfc!") == FOOD)
    check("whole word needs boundary", cat("kfcx") == OTHER)
    // ---- richer merchant coverage
    check("paan shop is food", cat("The pandit ji paan shop") == FOOD)
    check("chai", cat("Sunrise Chai Point") == FOOD)
    check("kirana", cat("Gupta Kirana") == GROCERIES)
    check("general store is groceries not shopping", cat("Ramesh General Store") == GROCERIES)
    check("medical store is health not shopping", cat("Sharma Medical Store") == HEALTH)
    check("youtube premium is entertainment not bills", cat("YouTube Premium") == ENTERTAINMENT)
    check("jio cinema is entertainment not a phone bill", cat("JioCinema") == ENTERTAINMENT)
    check("jio recharge is a bill", cat("Jio Prepaid Recharge") == BILLS)
    check("namma yatri", cat("Namma Yatri") == TRAVEL)
    check("petrol pump", cat("Sri Balaji Petrol Pump") == TRAVEL)
    check("rent", cat("House Rent") == BILLS)
    check("lic", cat("LIC of India") == BILLS)
    check("amazon still shopping", cat("Amazon Seller Services") == SHOPPING)
    check("a plain shop is shopping", cat("Kumar Mobile Shop") == SHOPPING)
    // ---- things that must not match inside other words
    check("Metropolis labs are not metro travel", cat("Metropolis Healthcare") == HEALTH)
    check("Mandir is not a mandi", cat("Hanuman Mandir") == OTHER)
    check("Corporation is not a ration shop", cat("Municipal Corporation Tax Office") == BILLS)
    check("Healthy Bites is not health", cat("Healthy Bites") == OTHER)
    check("Sweet Home is not a sweet shop", cat("Sweet Home") == OTHER)
    // ---- people
    check("person with first name and surname", cat("Rahul Sharma") == TRANSFER)
    check("person in capitals", cat("PRIYA SINGH") == TRANSFER)
    check("person with initial", cat("R. Kumar") == TRANSFER)
    check("phone number UPI ID is a person", cat("9876543210@ybl") == TRANSFER)
    check("business with a surname is not a person", cat("Sharma Traders") == OTHER)
    check("unknown brand is not a person", cat("Blue Tokai") == OTHER)
    check("single word is not a person", cat("Zepto") == GROCERIES && cat("Rahul") == OTHER)
    check("a keyword beats the person rule", cat("Swiggy Kumar") == FOOD)
    check("digits are word chars", cat("1mg") == HEALTH && cat("21mg") == OTHER)
    check("card bill by biller name", cat("HDFC BANK CREDIT CARD", "Rs 5000 sent via UPI") == TRANSFER)
    check("card bill sbi card", cat("SBICARD", "") == TRANSFER)
    check("card bill by text", cat(null, "Rs 5000 debited from A/c XX12 for Credit Card bill payment") == TRANSFER)
    check("card bill when merchant is cred", cat("CRED", "Rs 5000 paid for credit card bill") == TRANSFER)
    check("cred alone stays bills", cat("CRED", "Rs 500 paid") == BILLS)
    check("card spend is not a bill", cat("Swiggy", "ICICI Bank Credit Card XX1234 used for INR 300 at Swiggy") == FOOD)
    check("card spend at unknown shop", cat("Raju Stores", "Credit Card XX1234 used for INR 300") == SHOPPING)
    checks.assertAll()
    }
}
