package com.appwork.mandisamiti.domain.sixr

/** Copy of backend/app/emandi_fieldmap.json. A test in Task 13 fails when the two differ. */
internal const val BUNDLED_FIELDMAP_JSON: String = """
{
  "schemaVersion": 1,
  "version": "2026-11-30.1",
  "formPath": "/Traders/add_six_r",
  "issuedPath": "/Traders/generated_6R",
  "fields": {
    "tradeMandi": "trade_mandi", "date": "dateofissue",
    "sellerDetails": "vikreta_details", "sellerMobile": "vikreta_mobile",
    "traderType": "trader_type", "crop": "crop_code",
    "variety": "crop_type_code", "varietyText": ["crop_type", "crop_name_eng"],
    "grade": "", "gradeText": "gradename",
    "weight": "crop_qty", "rate": "crop_rate",
    "amount": "crop_amount", "mandiFee": "mandi_fees", "cess": "development_cess", "total": "total_amount",
    "captcha": "DNTCaptchaInputText", "upMandiSthal": "IsUpMandiSthal",
    "feePercent": "", "cessPercent": "", "directLicense": "", "minRate": "", "maxRate": ""
  },
  "login": { "username": "", "password": "", "captchaInput": "", "captchaImage": "", "submit": "" },
  "captchaImage": "",
  "confirm": { "save": "", "yes": "" },
  "result": { "serialRegex": "", "successMarker": "", "rejectionMarkers": [] },
  "issued": { "fromDate": "", "toDate": "", "search": "", "rows": "", "serialColumn": -1, "cropColumn": -1, "weightColumn": -1, "rateColumn": -1 },
  "fillOrder": ["tradeMandi", "date", "sellerDetails", "sellerMobile", "traderType", "crop", "variety", "grade", "weight", "rate"],
  "timeoutMs": 20000,
  "css": "header, nav, footer { display: none !important; } input, select, textarea { font-size: 16px !important; min-height: 44px; width: 100% !important; } [class*=\"col-\"] { width: 100% !important; float: none !important; }",
  "cropOptions": [
    {"value": "6", "label": "गेहूं"}, {"value": "1", "label": "धान"}, {"value": "2", "label": "चावल"},
    {"value": "4", "label": "बाजरा"}, {"value": "5", "label": "मक्का"}, {"value": "7", "label": "जौ"},
    {"value": "12", "label": "चना"}, {"value": "23", "label": "लाही तथा सरसो"}, {"value": "17", "label": "सोयाबीन"},
    {"value": "21", "label": "मूँगफली"}, {"value": "19", "label": "ग्वार"}, {"value": "14", "label": "अरहर"},
    {"value": "11", "label": "मूंग"}, {"value": "10", "label": "उर्द"}, {"value": "15", "label": "मसूर"},
    {"value": "22", "label": "तिल"}, {"value": "3", "label": "ज्वार"}, {"value": "13", "label": "मटर"}
  ],
  "gradeOptions": [
    {"value": "4", "label": "FAQ"}, {"value": "9", "label": "Non-FAQ"}, {"value": "10", "label": "Grade A"}
  ]
}
"""
