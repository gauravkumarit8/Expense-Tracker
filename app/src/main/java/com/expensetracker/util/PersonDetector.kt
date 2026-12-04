package com.autoexpensetracker.util

/**
 * Whether a payment's counterparty looks like a PERSON rather than a business.
 *
 * Used so that a UPI payment to "Ravi Kumar" lands in Transfer ("sent to a
 * person") instead of being dumped in Other. It is deliberately conservative:
 * a name counts only when it has 2-3 plain-letter words, none of them a
 * business word (shop, store, foods, traders, pvt, ltd ...), and at least one
 * is a common Indian first name or surname. An unusual name, or an unknown
 * brand ("Blue Tokai"), stays uncategorised rather than being guessed. A phone
 * number used as a UPI ID ("9876543210@ybl") is a person by itself.
 *
 * Pure Kotlin so it can be tested without Android.
 */
object PersonDetector {

    private val PHONE_VPA = Regex("^[6-9][0-9]{9}@[A-Za-z]+$")

    private val BUSINESS_WORDS = setOf(
        "store", "stores", "shop", "shops", "mart", "market", "traders", "trader", "trading", "enterprises", "enterprise",
        "pvt", "ltd", "llp", "inc", "corp", "company", "co", "services", "service", "foods", "food", "restaurant", "hotel",
        "cafe", "bakery", "sweets", "sweet", "medical", "medicals", "pharmacy", "clinic", "hospital", "school", "college",
        "academy", "institute", "bank", "finance", "dept", "department", "agency", "electricals", "electronics", "motors",
        "auto", "garage", "petrol", "fuel", "gas", "dairy", "kirana", "general", "supermarket", "salon", "parlour", "parlor",
        "gym", "fitness", "travels", "tours", "cabs", "taxi", "tech", "technologies", "solutions", "systems", "industries",
        "works", "center", "centre", "stall", "cart", "tea", "chai", "paan", "juice", "kitchen", "bhandar", "mandir",
        "temple", "trust", "foundation", "society", "association", "club", "studio", "labs", "lab", "mobile", "mobiles",
        "jewellers", "jewellery", "cloth", "clothing", "fashion", "boutique", "furniture", "hardware", "stationery"
    )

    // Common Indian first names and surnames. Not exhaustive: a name missing here is
    // simply left uncategorised.
    private val NAMES = setOf(
        // surnames and family names
        "kumar", "singh", "sharma", "verma", "gupta", "yadav", "patel", "shah", "mehta", "jain", "reddy", "rao", "nair",
        "iyer", "iyengar", "das", "roy", "khan", "ali", "ahmed", "ansari", "pandey", "mishra", "tiwari", "tripathi", "dubey",
        "chauhan", "joshi", "kulkarni", "patil", "pawar", "shinde", "jadhav", "kamble", "gaikwad", "more", "desai", "bhatt",
        "chopra", "kapoor", "malhotra", "khanna", "arora", "bansal", "agarwal", "aggarwal", "goel", "garg", "mittal", "saxena",
        "srivastava", "thakur", "rajput", "chaudhary", "choudhary", "kushwaha", "maurya", "prasad", "pillai", "menon",
        "naidu", "chowdhury", "banerjee", "mukherjee", "chatterjee", "ghosh", "bose", "sen", "dutta", "mondal", "sinha",
        "jha", "rana", "bhatia", "sethi", "grover", "walia", "gill", "dhillon", "sandhu", "bajwa", "kaur", "devi", "begum",
        "bibi", "sheikh", "shaikh", "siddiqui", "qureshi", "mohammed", "mohd", "muhammad", "hussain", "hasan", "farooqui",
        "lal", "ram", "nath", "chand", "raj", "dev", "bhai", "ben", "kutty", "krishnan", "subramanian", "venkatesh", "murthy",
        "shetty", "hegde", "bhat", "pai", "kamath", "gowda", "naik", "rathod", "solanki", "parmar", "vyas", "trivedi", "dave",
        // men
        "ravi", "rahul", "amit", "sumit", "ajay", "vijay", "sanjay", "rakesh", "mukesh", "suresh", "ramesh", "mahesh",
        "dinesh", "rajesh", "anil", "sunil", "manoj", "deepak", "vikas", "vishal", "ashok", "naresh", "pankaj", "pradeep",
        "sandeep", "sachin", "arjun", "rohit", "mohit", "nitin", "gaurav", "saurabh", "abhishek", "ankit", "ankur", "akash",
        "aakash", "ashish", "alok", "anand", "anuj", "arun", "arvind", "ashwin", "bharat", "chetan", "gopal", "govind",
        "hari", "harish", "himanshu", "jatin", "kamal", "karan", "kartik", "kishore", "krishna", "kunal", "lokesh", "manish",
        "mayank", "milind", "mohan", "naveen", "neeraj", "nikhil", "nilesh", "omprakash", "prakash", "prashant", "pratik",
        "pramod", "rajendra", "rajiv", "rajan", "ranjit", "rishabh", "ritesh", "rohan", "sagar", "sameer", "sandesh",
        "santosh", "satish", "shubham", "siddharth", "sourav", "subhash", "sudhir", "sunny", "surendra", "tarun", "tushar",
        "umesh", "varun", "vinay", "vinod", "vivek", "yash", "yogesh", "shyam", "gaurang", "devendra", "dharmendra",
        // women
        "priya", "pooja", "puja", "neha", "anita", "sunita", "kavita", "sangeeta", "rekha", "geeta", "gita", "seema",
        "meena", "ritu", "nisha", "shweta", "swati", "divya", "anjali", "sneha", "sapna", "sonia", "sonam", "rani",
        "radha", "laxmi", "lakshmi", "sita", "savita", "sarita", "shalini", "shobha", "usha", "vandana", "varsha", "vidya",
        "komal", "kiran", "kajal", "jyoti", "jaya", "indu", "heena", "deepa", "durga", "bhavna", "archana", "aarti",
        "arti", "asha", "alka", "ankita", "payal", "preeti", "pinky", "poonam", "pallavi", "mamta", "manju", "madhu",
        "nandini", "nirmala", "padma", "parul", "rashmi", "reena", "renu", "rupali", "sakshi", "shilpa", "simran", "sushma",
        "tanvi", "tina", "vaishali", "yamini", "zoya", "fatima", "ayesha", "shabana", "farhan", "imran", "irfan", "salman",
        "salim", "wasim", "zaheer", "nadeem", "shahid", "asif", "arif", "rizwan", "sajid", "javed", "aamir", "aman"
    )

    fun looksLikePerson(merchant: String?): Boolean {
        if (merchant == null) return false
        val t = merchant.trim()
        if (t.isEmpty() || t.length > 40) return false
        if (PHONE_VPA.matches(t)) return true
        if (t.contains('@') || t.any { it.isDigit() }) return false

        val tokens = t.split(Regex("[\\s.]+")).filter { it.isNotEmpty() }
        if (tokens.size < 2 || tokens.size > 3) return false
        val lower = tokens.map { it.lowercase().replace("'", "") }
        if (lower.any { it in BUSINESS_WORDS }) return false
        if (!lower.all { token -> token.isNotEmpty() && token.all { it.isLetter() } }) return false
        return lower.any { it in NAMES }
    }
}
