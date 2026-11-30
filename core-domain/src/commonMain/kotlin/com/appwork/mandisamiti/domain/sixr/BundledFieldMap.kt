package com.appwork.mandisamiti.domain.sixr

/** Copy of backend/app/emandi_fieldmap.json. A test in Task 13 fails when the two differ. */
internal const val BUNDLED_FIELDMAP_JSON: String = """
{
  "schemaVersion": 1,
  "version": "2026-11-30.2",
  "formPath": "/Traders/add_six_r",
  "issuedPath": "/Traders/generated_6R",
  "fields": {
    "tradeMandi": "trade_mandi", "date": "dateofissue",
    "sellerDetails": "vikreta_details", "sellerMobile": "vikreta_mobile",
    "traderType": "trader_type", "crop": "crop_code",
    "variety": "crop_type_code", "varietyText": ["crop_type", "crop_name_eng"],
    "grade": "grade", "gradeText": "gradename",
    "weight": "crop_qty", "rate": "crop_rate",
    "amount": "crop_amount", "mandiFee": "mandi_fees", "cess": "development_cess", "total": "total_amount",
    "captcha": "DNTCaptchaInputText", "upMandiSthal": "IsUpMandiSthal",
    "feePercent": "#mandi_fees", "cessPercent": "#development_fees", "directLicense": "", "minRate": "", "maxRate": ""
  },
  "login": { "username": "Email", "password": "Password", "captchaInput": "DNTCaptchaInputText", "captchaImage": "#dntCaptchaImg", "submit": "#btnsubmit" },
  "captchaImage": "#dntCaptchaImg",
  "confirm": { "save": "#submitbtn", "yes": ".swal-button--cancel" },
  "result": { "serialRegex": "", "successMarker": "", "rejectionMarkers": [] },
  "issued": { "fromDate": "", "toDate": "", "search": "", "rows": "", "serialColumn": -1, "cropColumn": -1, "weightColumn": -1, "rateColumn": -1 },
  "fillOrder": ["tradeMandi", "date", "sellerDetails", "sellerMobile", "traderType", "crop", "variety", "grade", "weight", "rate"],
  "timeoutMs": 20000,
  "css": "header, nav, footer { display: none !important; } input, select, textarea { font-size: 16px !important; min-height: 44px; width: 100% !important; } [class*=\"col-\"] { width: 100% !important; float: none !important; }",
  "cropOptions": [
    {"value": "25", "label": "अण्डी"}, {"value": "62", "label": "अदरक(हरी)"}, {"value": "14", "label": "अरहर"},
    {"value": "125", "label": "अरहर दाल"}, {"value": "24", "label": "अलसी"}, {"value": "58", "label": "आलू"},
    {"value": "174", "label": "इमारती लकड़ी"}, {"value": "10", "label": "उर्द"}, {"value": "126", "label": "उरद दाल"},
    {"value": "115", "label": "कत्था"}, {"value": "43", "label": "खटाई,आमचूर"}, {"value": "47", "label": "खाण्डसारी(सामान्य)"},
    {"value": "46", "label": "गुड़ (सामान्य)"}, {"value": "28", "label": "गुल्लू"}, {"value": "19", "label": "ग्वार"},
    {"value": "6", "label": "गेहूँ"}, {"value": "112", "label": "गोंद"}, {"value": "111", "label": "घी"},
    {"value": "12", "label": "चना"}, {"value": "123", "label": "चना दाल"}, {"value": "2", "label": "चावल"},
    {"value": "185", "label": "चावल(खण्डा"}, {"value": "57", "label": "चिकोरी"}, {"value": "9", "label": "जई"},
    {"value": "52", "label": "जगरी(सामान्य)"}, {"value": "32", "label": "जूट"}, {"value": "177", "label": "जलावनी लकड़ी"},
    {"value": "3", "label": "ज्वार"}, {"value": "44", "label": "जीरा"}, {"value": "7", "label": "जौ"},
    {"value": "64", "label": "टमाटर"}, {"value": "35", "label": "ढैंचा"}, {"value": "18", "label": "ढैंचा(बीज)"},
    {"value": "114", "label": "तेंदू की पत्ती"}, {"value": "38", "label": "तम्बाकू"}, {"value": "22", "label": "तिल"},
    {"value": "173", "label": "दाल मिक्स"}, {"value": "39", "label": "धनिया"}, {"value": "1", "label": "धान"},
    {"value": "86", "label": "नींबू"}, {"value": "40", "label": "पकी मिर्च"}, {"value": "34", "label": "पटसन"},
    {"value": "59", "label": "प्याज"}, {"value": "178", "label": "प्रसंस्कृत लकड़ी"}, {"value": "175", "label": "पॉपुलर लकड़ी"},
    {"value": "48", "label": "पोस्ता"}, {"value": "8", "label": "बेझर"}, {"value": "29", "label": "बर्र अथवा कुसुम(बीज)"},
    {"value": "4", "label": "बाजरा"}, {"value": "5", "label": "मक्का"}, {"value": "53", "label": "मखाना"},
    {"value": "11", "label": "मूंग"}, {"value": "124", "label": "मूंग दाल"}, {"value": "21", "label": "मूँगफली"},
    {"value": "121", "label": "मूंगफली दाना"}, {"value": "13", "label": "मटर"}, {"value": "122", "label": "मटर की दाल"},
    {"value": "127", "label": "मंडवा"}, {"value": "117", "label": "मत्स्य"}, {"value": "55", "label": "मेंथा प्रजाति की हर्ब और मिन्ट *4"},
    {"value": "41", "label": "मेथी(बीज)"}, {"value": "37", "label": "मेसूटा"}, {"value": "15", "label": "मसूर"},
    {"value": "172", "label": "मसूर दाल"}, {"value": "49", "label": "महुआ का फूल( सूखा )"}, {"value": "27", "label": "महुआ की गुठली"},
    {"value": "63", "label": "मिर्च(हरी)"}, {"value": "176", "label": "यूकेलिप्टस लकड़ी"}, {"value": "31", "label": "रुई (ओटी हुयी और बिना ओटी)"},
    {"value": "50", "label": "राब(सामान्य)"}, {"value": "36", "label": "रामबांस"}, {"value": "113", "label": "लकड़ी"},
    {"value": "182", "label": "लकड़ी डंडा"}, {"value": "183", "label": "लकड़ी विनियर"}, {"value": "60", "label": "लहसुन"},
    {"value": "116", "label": "लाख"}, {"value": "23", "label": "लाही तथा सरसो *2"}, {"value": "16", "label": "लोबिया(बीज)"},
    {"value": "51", "label": "शक्कर(सामान्य)"}, {"value": "120", "label": "शिमला मिर्च"}, {"value": "33", "label": "सनई का रेशा"},
    {"value": "20", "label": "सनई(बीज)"}, {"value": "56", "label": "सुपारी"}, {"value": "181", "label": "सुपारी"},
    {"value": "30", "label": "सूरजमुखी(बीज)"}, {"value": "26", "label": "सेंहुआ(बीज)"}, {"value": "17", "label": "सोयाबीन"},
    {"value": "45", "label": "सौंफ"}, {"value": "42", "label": "हल्दी"}
  ],
  "gradeOptions": [
    {"value": "4", "label": "FAQ"}, {"value": "9", "label": "Non-FAQ"}, {"value": "10", "label": "Grade A"}
  ]
}
"""
