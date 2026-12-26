// What the made-up forms and papers say, in every language.

export const FIELDS_ABROAD = ['requestType', 'legalName', 'tradeName', 'entityType', 'address', 'country', 'taxNumber', 'contactName', 'email', 'phone',
  'bankName', 'accountHolder', 'accountNumber', 'bankCode', 'date']
export const FIELDS_INDIA = ['requestType', 'legalName', 'tradeName', 'entityType', 'address', 'state', 'pan', 'gstin', 'msme', 'contactName', 'email', 'phone',
  'bankName', 'accountHolder', 'accountNumber', 'ifsc', 'date']

export const WORDS = {
  en: {
    language: 'English', title: 'Supplier registration form', intro: 'Please complete every field and return the signed form with your documents.',
    sections: ['Company', 'Contact', 'Bank details', 'Confirmation'], sample: 'Made-up sample for testing. Not a real document.',
    requestType: 'Type of request', kinds: ['New supplier', 'Change to existing details'], legalName: 'Registered company name', tradeName: 'Trading as', entityType: 'Legal form',
    address: 'Registered office', country: 'Country', state: 'State', pan: 'PAN', gstin: 'GSTIN', msme: 'MSME registered', yes: 'Yes', no: 'No', contactName: 'Contact person',
    email: 'E-mail', phone: 'Telephone', bankName: 'Bank', accountHolder: 'Name on the account', accountNumber: 'Account number', ifsc: 'IFSC', date: 'Date',
    declaration: 'We confirm that the details above are true and complete.', signature: 'Signed for the company', stamp: 'Company seal',
    entities: ['Private Limited', 'Public Limited', 'LLP / Partnership', 'Sole Proprietor'],
    bankTitle: 'Confirmation of bank account', bankText: 'We confirm that the account below is held with us and is open for incoming payments.', bankSign: 'Customer Services', holder: 'Account holder',
    taxName: 'Name of business', taxAddress: 'Business address', taxForm: 'Legal form', taxSince: 'Registered since', taxStatus: 'Status', active: 'Active', slip: 'Bank account details', statement: 'Account statement',
    opening: 'Opening balance', closing: 'Closing balance', movement: 'Payment received', bill: ['Electricity bill', 'Customer', 'Amount due', 'Supply address'],
  },
  de: {
    language: 'German', title: 'Lieferantenstammblatt', intro: 'Bitte füllen Sie alle Felder aus und senden Sie das unterschriebene Formular mit den Nachweisen zurück.',
    sections: ['Unternehmen', 'Ansprechpartner', 'Bankverbindung', 'Bestätigung'], sample: 'Erfundenes Muster zum Testen. Kein echtes Dokument.',
    requestType: 'Art der Meldung', kinds: ['Neuer Lieferant', 'Änderung bestehender Daten'], legalName: 'Firmenname laut Handelsregister', tradeName: 'Handelsname', entityType: 'Rechtsform',
    address: 'Geschäftsanschrift', country: 'Land', contactName: 'Ansprechpartner', email: 'E-Mail', phone: 'Telefon', bankName: 'Kreditinstitut', accountHolder: 'Kontoinhaber',
    accountNumber: 'IBAN', date: 'Datum', declaration: 'Wir bestätigen, dass die obigen Angaben richtig und vollständig sind.', signature: 'Unterschrift', stamp: 'Firmenstempel',
    bankTitle: 'Bestätigung der Bankverbindung', bankText: 'Wir bestätigen, dass das folgende Konto bei uns geführt wird.', bankSign: 'Kundenservice', holder: 'Kontoinhaber',
    taxName: 'Name des Unternehmens', taxAddress: 'Anschrift', taxForm: 'Rechtsform', taxSince: 'Erteilt am', taxStatus: 'Status', active: 'gültig', slip: 'Bankverbindung', statement: 'Kontoauszug',
    opening: 'Alter Kontostand', closing: 'Neuer Kontostand', movement: 'Zahlungseingang',
  },
  fr: {
    language: 'French', title: 'Fiche de création fournisseur', intro: 'Merci de remplir tous les champs et de renvoyer la fiche signée avec les justificatifs.',
    sections: ['Entreprise', 'Contact', 'Coordonnées bancaires', 'Attestation'], sample: 'Exemple inventé pour des tests. Document sans valeur.',
    requestType: 'Nature de la demande', kinds: ['Nouveau fournisseur', 'Modification de données existantes'], legalName: 'Raison sociale', tradeName: 'Nom commercial', entityType: 'Forme juridique',
    address: 'Adresse du siège', country: 'Pays', contactName: 'Interlocuteur', email: 'Courriel', phone: 'Téléphone', bankName: 'Banque', accountHolder: 'Titulaire du compte',
    accountNumber: 'IBAN', date: 'Date', declaration: 'Nous attestons que les informations ci-dessus sont exactes et complètes.', signature: 'Signature', stamp: "Cachet de l'entreprise",
    bankTitle: "Attestation de titularité d'un compte", bankText: 'Nous attestons que le compte ci-dessous est ouvert dans nos livres.', bankSign: 'Service clientèle', holder: 'Titulaire du compte',
    taxName: 'Dénomination', taxAddress: "Adresse de l'établissement", taxForm: 'Catégorie juridique', taxSince: 'Active depuis le', taxStatus: "État de l'entreprise", active: 'Active', slip: "Relevé d'identité bancaire", statement: 'Relevé de compte',
    opening: 'Ancien solde', closing: 'Nouveau solde', movement: 'Virement reçu',
  },
  es: {
    language: 'Spanish', title: 'Ficha de alta de proveedor', intro: 'Rellene todos los campos y devuelva la ficha firmada junto con los documentos.',
    sections: ['Empresa', 'Contacto', 'Datos bancarios', 'Confirmación'], sample: 'Ejemplo inventado para pruebas. No es un documento real.',
    requestType: 'Tipo de solicitud', kinds: ['Proveedor nuevo', 'Cambio de datos existentes'], legalName: 'Razón social', tradeName: 'Nombre comercial', entityType: 'Forma jurídica',
    address: 'Domicilio social', country: 'País', contactName: 'Persona de contacto', email: 'Correo electrónico', phone: 'Teléfono', bankName: 'Banco', accountHolder: 'Titular de la cuenta',
    accountNumber: 'IBAN', date: 'Fecha', declaration: 'Declaramos que los datos anteriores son verdaderos y completos.', signature: 'Firma', stamp: 'Sello de la empresa',
    bankTitle: 'Certificado de titularidad de cuenta', bankText: 'Certificamos que la cuenta siguiente está abierta en nuestra entidad.', bankSign: 'Atención al cliente', holder: 'Titular de la cuenta',
    taxName: 'Razón social', taxAddress: 'Domicilio fiscal', taxForm: 'Forma jurídica', taxSince: 'Fecha de alta', taxStatus: 'Situación', active: 'Activo', slip: 'Datos de la cuenta', statement: 'Extracto de cuenta',
    opening: 'Saldo anterior', closing: 'Saldo actual', movement: 'Transferencia recibida', bill: ['Factura de electricidad', 'Cliente', 'Importe a pagar', 'Dirección de suministro'],
  },
  it: {
    language: 'Italian', title: 'Scheda anagrafica fornitore', intro: 'Compilare tutti i campi e restituire la scheda firmata con i documenti.',
    sections: ['Azienda', 'Contatto', 'Coordinate bancarie', 'Conferma'], sample: 'Esempio inventato per prove. Non è un documento reale.',
    requestType: 'Tipo di richiesta', kinds: ['Nuovo fornitore', 'Modifica di dati esistenti'], legalName: 'Ragione sociale', tradeName: 'Nome commerciale', entityType: 'Forma giuridica',
    address: 'Sede legale', country: 'Paese', contactName: 'Persona di contatto', email: 'E-mail', phone: 'Telefono', bankName: 'Banca', accountHolder: 'Intestatario del conto',
    accountNumber: 'IBAN', date: 'Data', declaration: 'Dichiariamo che i dati sopra indicati sono veri e completi.', signature: 'Firma', stamp: "Timbro dell'azienda",
    bankTitle: 'Attestazione di conto corrente', bankText: 'Attestiamo che il conto seguente è aperto presso di noi.', bankSign: 'Servizio clienti', holder: 'Intestatario del conto',
    taxName: 'Denominazione', taxAddress: 'Domicilio fiscale', taxForm: 'Forma giuridica', taxSince: 'Data di inizio attività', taxStatus: 'Stato', active: 'Attiva', slip: 'Coordinate bancarie', statement: 'Estratto conto',
  },
  zh: {
    language: 'Chinese', title: '供应商登记表', intro: '请填写所有栏目，签字盖章后连同证明文件一并寄回。',
    sections: ['企业信息', '联系方式', '银行信息', '声明'], sample: '虚构样本，仅供测试，不是真实文件。',
    requestType: '申请类型', kinds: ['新供应商', '变更现有信息'], legalName: '企业名称', tradeName: '商号', entityType: '企业类型',
    address: '注册地址', country: '国家', contactName: '联系人', email: '电子邮箱', phone: '联系电话', bankName: '开户银行', accountHolder: '账户名称',
    accountNumber: '银行账号', date: '日期', declaration: '本公司声明以上信息真实、完整。', signature: '授权代表签字', stamp: '公司盖章',
    bankTitle: '开户证明', bankText: '兹证明下列账户在我行开立，状态正常。', bankSign: '客户服务部', holder: '账户名称',
    taxName: '名称', taxAddress: '住所', taxForm: '类型', taxSince: '成立日期', taxStatus: '登记状态', active: '存续', slip: '账户信息', statement: '账户对账单',
    opening: '期初余额', closing: '期末余额', movement: '收到转账',
  },
  hi: {
    language: 'Hindi', title: 'विक्रेता पंजीकरण फ़ॉर्म', intro: 'कृपया सभी जानकारी भरें और हस्ताक्षर करके दस्तावेज़ों के साथ वापस भेजें।',
    sections: ['व्यवसाय', 'संपर्क', 'बैंक विवरण', 'घोषणा'], sample: 'परीक्षण के लिए बनाया गया काल्पनिक नमूना। असली दस्तावेज़ नहीं।',
    requestType: 'अनुरोध का प्रकार', kinds: ['नया विक्रेता', 'मौजूदा विवरण में बदलाव'], legalName: 'व्यवसाय का कानूनी नाम', tradeName: 'व्यापारिक नाम', entityType: 'व्यवसाय का प्रकार',
    address: 'पंजीकृत पता', state: 'राज्य', pan: 'पैन', gstin: 'जीएसटीआईएन', msme: 'एमएसएमई पंजीकृत', yes: 'हाँ', no: 'नहीं', contactName: 'संपर्क व्यक्ति',
    email: 'ईमेल', phone: 'फ़ोन', bankName: 'बैंक का नाम', accountHolder: 'खाताधारक का नाम', accountNumber: 'खाता संख्या', ifsc: 'आईएफ़एससी कोड', date: 'दिनांक',
    declaration: 'हम घोषणा करते हैं कि ऊपर दी गई जानकारी सही और पूरी है।', signature: 'अधिकृत हस्ताक्षर', stamp: 'कंपनी की मुहर',
    entities: ['प्राइवेट लिमिटेड', 'पब्लिक लिमिटेड', 'एलएलपी / साझेदारी', 'एकल स्वामित्व'],
    bankTitle: 'बैंक खाते की पुष्टि', bankText: 'हम पुष्टि करते हैं कि नीचे दिया गया खाता हमारे बैंक में है।', bankSign: 'ग्राहक सेवा', holder: 'खाताधारक',
    slip: 'बैंक खाते का विवरण', statement: 'खाता विवरण', opening: 'प्रारंभिक शेष', closing: 'अंतिम शेष', movement: 'प्राप्त भुगतान',
    gst: ['जीएसटी पंजीकरण प्रमाणपत्र', 'पंजीकरण संख्या (जीएसटीआईएन)', 'कानूनी नाम', 'व्यवसाय का मुख्य स्थान', 'राज्य', 'पंजीकरण की तिथि'],
    panCard: ['स्थायी खाता संख्या (पैन) अभिलेख', 'नाम', 'स्थायी खाता संख्या', 'निगमन की तिथि'],
  },
}
WORDS.en.gst = ['Goods and services tax: registration details', 'GSTIN', 'Legal name', 'Principal place of business', 'State', 'Date of registration']
WORDS.en.panCard = ['Income tax: PAN details', 'Name', 'Permanent Account Number', 'Date of incorporation']

/** What each country calls its numbers and its official paper. */
export const COUNTRIES = {
  DE: { english: 'Germany', own: 'Deutschland', lang: 'de', tax: 'USt-IdNr.', code: 'BIC', office: 'Finanzamt Musterstadt', paper: 'Bescheinigung über die Umsatzsteuer-Identifikationsnummer', bank: 'Musterbank Nordheim' },
  FR: { english: 'France', own: 'France', lang: 'fr', tax: 'N° TVA intracommunautaire', code: 'BIC', office: 'Répertoire des entreprises de Villexemple', paper: "Avis de situation au répertoire des entreprises", bank: 'Banque Exemple du Val' },
  ES: { english: 'Spain', own: 'España', lang: 'es', tax: 'NIF', code: 'BIC', office: 'Oficina Tributaria de Villaejemplo', paper: 'Tarjeta acreditativa del número de identificación fiscal', bank: 'Banco Ejemplo Norte' },
  MX: { english: 'Mexico', own: 'México', lang: 'es', tax: 'RFC', code: 'SWIFT', account: 'CLABE interbancaria', office: 'Oficina Fiscal de Ciudad Muestra', paper: 'Constancia de situación fiscal', bank: 'Banco Muestra del Centro' },
  CN: { english: 'China', own: '中国', lang: 'zh', tax: '统一社会信用代码', code: '联行号', office: '样本市登记机关', paper: '营业执照', bank: '样例银行样本市分行' },
  US: { english: 'United States', own: 'United States', lang: 'en', tax: 'EIN', code: 'Routing number (ABA)', office: 'Tax Office of Sampleville', paper: 'Notice of employer identification number', bank: 'Sampleville National Bank' },
  UK: { english: 'United Kingdom', own: 'United Kingdom', lang: 'en', tax: 'VAT number', code: 'Sort code', office: 'Tax Office of Exampleshire', paper: 'Certificate of VAT registration', bank: 'Exampleshire Counties Bank' },
  IT: { english: 'Italy', own: 'Italia', lang: 'it', tax: 'Partita IVA', code: 'BIC', office: 'Ufficio Tributario di Villaesempio', paper: 'Certificato di attribuzione della partita IVA', bank: 'Banca Esempio Centrale' },
  AE: { english: 'United Arab Emirates', own: 'United Arab Emirates', lang: 'en', tax: 'TRN', code: 'SWIFT', account: 'IBAN', office: 'Tax Office of Sample City', paper: 'Tax registration certificate', bank: 'Sample Gulf Bank' },
  IN: { english: 'India', own: 'India', lang: 'en', code: 'IFSC', bank: 'Navdeep Demo Bank' },
  HI: { english: 'India', own: 'भारत', lang: 'hi', code: 'आईएफ़एससी कोड', bank: 'नवदीप डेमो बैंक' },
}
