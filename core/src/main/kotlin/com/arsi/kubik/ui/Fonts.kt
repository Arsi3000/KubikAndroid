package com.arsi.kubik.ui

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.freetype.FreeTypeFontGenerator

/**
 * Шрифт интерфейса.
 *
 * Стандартный `BitmapFont()` в libGDX — это Arial 15 без кириллицы: русский текст
 * выходит квадратами. Поэтому собираем шрифт из TTF через FreeType, перечисляя
 * ВСЕ нужные глифы руками.
 *
 * Забытый символ не даёт ошибки — он просто рисуется пустым местом (или квадратом).
 * Отсюда [CHARS]: латиница, кириллица в обоих регистрах, ё/Ё, цифры, знаки препинания,
 * кавычки-ёлочки, тире и звёзды для экрана финиша (★☆ — их нет в WinAnsi,
 * они из блока Miscellaneous Symbols и в TTF DejaVu есть).
 *
 * Если TTF не найден (например, сборка без ассетов), честно отдаём стандартный
 * шрифт: интерфейс будет без кириллицы, но игра не упадёт.
 */
object Fonts {

    /** Все глифы, которые интерфейс может вывести. */
    const val CHARS: String =
        "АБВГДЕЁЖЗИЙКЛМНОПРСТУФХЦЧШЩЪЫЬЭЮЯ" +
            "абвгдеёжзийклмнопрстуфхцчшщъыьэюя" +
            "ABCDEFGHIJKLMNOPQRSTUVWXYZ" +
            "abcdefghijklmnopqrstuvwxyz" +
            "0123456789" +
            " .,:;!?()[]{}<>«»—–-+/*%|_=\"'`^&@#$~\\" +
            // «·» — разделитель в строках меню и карточек. Его не было в наборе,
            // и FreeType молча рисовал пустоту: «Легко  попыток 1» без точки.
            "★☆…№·" +
            // Символы карточек баффов. Каждый проверен на наличие в DejaVuSans:
            // если глифа нет, FreeType молча нарисует пустоту вместо иконки.
            "◆✜✦⚡⚑✱◈⬢⧫●■▲♥♦♣♠✚"

    /** Путь к TTF внутри ассетов (`android/src/main/assets/fonts/`). */
    const val TTF_PATH = "fonts/DejaVuSans.ttf"

    /**
     * @param size высота в пикселях; 20 читается на телефоне, 15 — мелко
     */
    fun load(size: Int = 20): BitmapFont {
        val ttf = Gdx.files.internal(TTF_PATH)
        if (!ttf.exists()) {
            Gdx.app.error("Kubik", "нет $TTF_PATH — кириллица выйдет квадратами")
            return BitmapFont()
        }
        val gen = FreeTypeFontGenerator(ttf)
        return try {
            val p = FreeTypeFontGenerator.FreeTypeFontParameter()
            p.size = size
            p.characters = CHARS
            p.color = Color(0.86f, 0.90f, 0.95f, 1f)
            // линейная фильтрация: без неё буквы на экране телефона «лестницей»
            p.minFilter = Texture.TextureFilter.Linear
            p.magFilter = Texture.TextureFilter.Linear
            p.genMipMaps = false
            gen.generateFont(p)
        } finally {
            gen.dispose()
        }
    }
}
