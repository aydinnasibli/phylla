// Hyphenation points the TypeScript reader got for these texts (the hyphen
// package, minWordLength 6, html: false, after lowerLetters), made with
// node from the same pattern files.
package com.aydinnasibli.phylla.core.reader

internal val HYPHEN_FIXTURE: List<Triple<String, String, IntArray>> = listOf(
    Triple("en", "International responsibility, unquestionably; the photographer's \"characteristically\" extraordinary associates. If x<y then everything afterwards needs hyphenation too. <<international>> Re\u00ADcognizance table presents.", intArrayOf(2, 5, 7, 11, 16, 20, 22, 25, 26, 32, 36, 40, 53, 56, 58, 70, 72, 75, 77, 79, 82, 88, 91, 93, 95, 102, 105, 129, 137, 140, 154, 158, 173, 176, 178, 182, 189)),
    Triple("en", "Notwithstanding, disproportionately\u2014hyphenation\u2013algorithm 12345 multiplication incomprehensibilities", intArrayOf(7, 12, 20, 23, 26, 30, 33, 38, 42, 50, 52, 67, 69, 72, 74, 81, 84, 87, 90, 92, 95, 96)),
    Triple("ru", "Электрификация всей страны, безусловно, превосходная идея; достопримечательности Санкт-Петербурга.", intArrayOf(4, 7, 9, 11, 24, 31, 36, 43, 46, 49, 61, 64, 67, 69, 71, 75, 77, 89, 92, 95)),
    Triple("uk", "Українська література надзвичайно різноманітна, письменники відображали непередбачуваність історії.", intArrayOf(4, 6, 13, 15, 17, 19, 25, 28, 31, 36, 39, 41, 43, 50, 55, 57, 63, 67, 69, 74, 76, 78, 81, 83, 85, 95)),
    Triple("be", "Беларуская мова з'яўляецца дзяржаўнай, літаратура развіваецца самастойна.", intArrayOf(2, 4, 6, 7, 20, 22, 23, 24, 30, 31, 34, 41, 43, 45, 47, 53, 55, 57, 58, 59, 64, 66, 67, 70)),
    Triple("bg", "Българският език принадлежи към южнославянската подгрупа, литературата е изключително богата.", intArrayOf(3, 6, 7, 9, 20, 23, 25, 34, 37, 39, 42, 43, 45, 51, 54, 60, 62, 64, 66, 68, 75, 78, 80, 83, 88, 90)),
    Triple("de", "Donaudampfschifffahrtsgesellschaft, Rechtsschutzversicherungsgesellschaften und Kraftfahrzeughaftpflichtversicherung.", intArrayOf(2, 5, 10, 16, 22, 24, 28, 42, 48, 51, 53, 56, 61, 63, 67, 72, 85, 89, 93, 97, 104, 107, 109, 112)),
    Triple("fr", "Anticonstitutionnellement, l'extraordinaire développement économique, particulièrement remarquable.", intArrayOf(2, 4, 8, 10, 12, 16, 19, 21, 31, 34, 36, 38, 46, 48, 51, 53, 61, 63, 73, 75, 77, 80, 82, 89, 92)),
    Triple("es", "Electroencefalografista, desafortunadamente, internacionalización y responsabilidades extraordinarias.", intArrayOf(4, 7, 9, 11, 13, 15, 18, 21, 28, 32, 34, 36, 38, 41, 47, 50, 52, 55, 57, 59, 61, 71, 74, 76, 78, 80, 82, 88, 91, 93, 95, 97)),
    Triple("it", "Precipitevolissimevolmente, l'internazionalizzazione delle responsabilità straordinarie.", intArrayOf(3, 5, 7, 9, 11, 14, 16, 18, 21, 24, 32, 35, 37, 40, 42, 45, 47, 50, 61, 65, 67, 69, 71, 80, 82, 84)),
    Triple("pt", "Inconstitucionalissimamente, a internacionalização das responsabilidades extraordinárias.", intArrayOf(2, 6, 8, 10, 12, 13, 15, 18, 20, 22, 25, 33, 36, 38, 40, 41, 43, 45, 47, 58, 61, 63, 65, 67, 69, 75, 78, 80, 82, 84, 86)),
    Triple("pl", "Konstantynopolitańczykowianeczka, odpowiedzialność międzynarodowa nadzwyczajnie.", intArrayOf(3, 7, 9, 11, 13, 15, 18, 21, 23, 26, 30, 36, 38, 41, 46, 54, 57, 59, 61, 63, 69, 72, 76)),
    Triple("nl", "Kindercarnavalsoptochtvoorbereidingswerkzaamheden, verantwoordelijkheid internationaal.", intArrayOf(3, 6, 9, 11, 15, 17, 22, 26, 28, 31, 36, 40, 44, 46, 54, 57, 61, 63, 67, 74, 77, 79, 81, 82)),
    Triple("sv", "Nordöstersjökustartilleriflygspaningssimulatoranläggningsmaterielunderhållsuppföljningssystemdiskussionsinläggsförberedelsearbeten, ansvarsfullt.", intArrayOf(4, 6, 9, 12, 16, 18, 21, 23, 25, 29, 32, 37, 39, 41, 43, 45, 48, 52, 57, 59, 61, 63, 67, 70, 78, 82, 87, 96, 99, 104, 106, 111, 114, 116, 118, 121, 123, 125, 127, 134, 139)),
    Triple("cs", "Nejnepravděpodobnějšími, nejneobhospodařovávatelnějšími, mezinárodní odpovědnost.", intArrayOf(3, 5, 9, 11, 13, 16, 19, 21, 28, 30, 32, 35, 37, 39, 41, 43, 45, 48, 51, 53, 59, 61, 63, 66, 71, 73, 76)),
    Triple("tr", "İstanbul'un insanlığın Öğretmenimiz ISLAKLIĞI ıslaklığı Muvaffakiyetsizleştiricileştiriveremeyebileceklerimizdenmişsinizcesine kitaplarımızdan.", intArrayOf(2, 5, 7, 8, 14, 17, 19, 25, 28, 30, 32, 38, 41, 43, 48, 51, 53, 58, 61, 63, 65, 68, 71, 74, 76, 78, 80, 83, 85, 87, 89, 91, 93, 95, 97, 99, 102, 104, 106, 109, 112, 115, 117, 120, 122, 124, 129, 132, 134, 136, 139)),
)
