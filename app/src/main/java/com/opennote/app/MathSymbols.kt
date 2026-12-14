package com.opennote.app

/**
 * One key of the math symbol bar: [label] is shown, [text] goes into text boxes and the clipboard, and [calc] (when
 * present) goes into the calculator, where constants keep their values.
 */
internal data class MathSymbol(val label: String, val text: String = label, val calc: String? = null, val description: String = "")

private fun symbols(vararg labels: String) = labels.map { MathSymbol(it) }

internal val MATH_SYMBOL_GROUPS: List<Pair<String, List<MathSymbol>>> = listOf(
    "Math" to listOf(
        MathSymbol("+", calc = "+"), MathSymbol("−", calc = "−"), MathSymbol("×", calc = "×"), MathSymbol("÷", calc = "÷"),
        MathSymbol("±"), MathSymbol("∓"), MathSymbol("·", calc = "·"), MathSymbol("="), MathSymbol("≠"), MathSymbol("≈"),
        MathSymbol("≡"), MathSymbol("<"), MathSymbol(">"), MathSymbol("≤"), MathSymbol("≥"), MathSymbol("≪"), MathSymbol("≫"),
        MathSymbol("∝"), MathSymbol("∞"), MathSymbol("√", calc = "√"), MathSymbol("∛", calc = "∛"),
        MathSymbol("²", calc = "²"), MathSymbol("³", calc = "³"), MathSymbol("⁻¹", calc = "⁻¹"),
        MathSymbol("xⁿ", text = "^", calc = "^"), MathSymbol("×10ⁿ", text = "×10^", calc = "×10^"),
        MathSymbol("!", calc = "!"), MathSymbol("°", calc = "°"), MathSymbol("′", calc = "′"), MathSymbol("″", calc = "″"), MathSymbol("%"), MathSymbol("‰"),
        MathSymbol("∑"), MathSymbol("∏"), MathSymbol("Δ", description = "Change (delta)"), MathSymbol("∠"),
        MathSymbol("→"), MathSymbol("←"), MathSymbol("↔"), MathSymbol("⇒"), MathSymbol("⇔"), MathSymbol("∴"),
        MathSymbol("∈"), MathSymbol("∉"), MathSymbol("⊂"), MathSymbol("∪"), MathSymbol("∩"), MathSymbol("∅"),
        MathSymbol("∀"), MathSymbol("∃"), MathSymbol("ℝ"), MathSymbol("ℕ"), MathSymbol("ℤ"), MathSymbol("ℂ"),
        MathSymbol("π", calc = "π", description = "Pi"), MathSymbol("e", calc = "e", description = "Euler's number")),
    "Calculus" to listOf(
        MathSymbol("∫", description = "Integral"), MathSymbol("∬", description = "Double integral"),
        MathSymbol("∭", description = "Triple integral"), MathSymbol("∮", description = "Closed (line) integral"),
        MathSymbol("∯", description = "Closed surface integral"), MathSymbol("∰", description = "Closed volume integral"),
        MathSymbol("∂", description = "Partial derivative"), MathSymbol("∂²", description = "Second partial derivative"),
        MathSymbol("∇", description = "Nabla (gradient)"), MathSymbol("∇²", description = "Laplacian"),
        MathSymbol("∇·", description = "Divergence"), MathSymbol("∇×", description = "Curl"),
        MathSymbol("d"), MathSymbol("dx"), MathSymbol("dt"), MathSymbol("d/dt", description = "Time derivative"),
        MathSymbol("◌̇", text = "\u0307", description = "Dot over the previous letter (time derivative, ẋ)"),
        MathSymbol("◌̈", text = "\u0308", description = "Two dots over the previous letter (second derivative, ẍ)"),
        MathSymbol("′", description = "Prime"), MathSymbol("″", description = "Double prime"), MathSymbol("‴", description = "Triple prime"),
        MathSymbol("lim", text = "lim "), MathSymbol("→"), MathSymbol("∞"), MathSymbol("∑"), MathSymbol("∏"),
        MathSymbol("∘", description = "Composition")),
    "Vectors" to listOf(
        MathSymbol("◌⃗", text = "\u20D7", description = "Vector arrow over the previous letter"),
        MathSymbol("◌̂", text = "\u0302", description = "Hat over the previous letter (unit vector)"),
        MathSymbol("v⃗"), MathSymbol("F⃗"), MathSymbol("a⃗"), MathSymbol("r⃗"), MathSymbol("p⃗"), MathSymbol("E⃗"), MathSymbol("B⃗"),
        MathSymbol("î", description = "Unit vector along x"), MathSymbol("ĵ", description = "Unit vector along y"),
        MathSymbol("k̂", description = "Unit vector along z"), MathSymbol("x̂"), MathSymbol("ŷ"), MathSymbol("ẑ"),
        MathSymbol("r̂"), MathSymbol("n̂"), MathSymbol("θ̂"), MathSymbol("φ̂"),
        MathSymbol("·", calc = "·", description = "Dot product"), MathSymbol("×", calc = "×", description = "Cross product"),
        MathSymbol("‖", description = "Magnitude ‖v‖"), MathSymbol("|"), MathSymbol("⟨"), MathSymbol("⟩"),
        MathSymbol("⊗", description = "Tensor product"), MathSymbol("⊥"), MathSymbol("∥")),
    "Superscript" to (symbols("⁰", "¹", "²", "³", "⁴", "⁵", "⁶", "⁷", "⁸", "⁹", "⁺", "⁻").map { it.copy(calc = it.text) } +
        symbols("⁼", "⁽", "⁾", "ⁿ", "ⁱ", "ᵃ", "ᵇ", "ᶜ", "ᵈ", "ᵉ", "ᶠ", "ᵍ", "ʰ", "ʲ", "ᵏ", "ˡ", "ᵐ", "ᵒ", "ᵖ", "ʳ", "ˢ",
            "ᵗ", "ᵘ", "ᵛ", "ʷ", "ˣ", "ʸ", "ᶻ", "°") +
        listOf(MathSymbol("xⁿ", text = "^", calc = "^"), MathSymbol("×10ⁿ", text = "×10^", calc = "×10^"))),
    "Subscript" to symbols("₀", "₁", "₂", "₃", "₄", "₅", "₆", "₇", "₈", "₉", "₊", "₋", "₌", "₍", "₎",
        "ₐ", "ₑ", "ₒ", "ₓ", "ₕ", "ₖ", "ₗ", "ₘ", "ₙ", "ₚ", "ₛ", "ₜ", "ᵢ", "ⱼ", "ᵣ", "ᵤ", "ᵥ"),
    "Greek" to (symbols("α", "β", "γ", "δ", "ε", "ζ", "η", "θ", "ι", "κ", "λ", "μ", "ν", "ξ", "ο") +
        MathSymbol("π", calc = "π") +
        symbols("ρ", "σ", "τ", "υ", "φ", "χ", "ψ", "ω", "Γ", "Δ", "Θ", "Λ", "Ξ", "Π", "Σ", "Φ", "Ψ", "Ω")),
    "Constants" to listOf(
        MathSymbol("c", calc = "c", description = "Speed of light: 299 792 458 m/s"),
        MathSymbol("h", calc = "h", description = "Planck constant: 6.626 070 15 × 10⁻³⁴ J·s"),
        MathSymbol("ℏ", calc = "ℏ", description = "Reduced Planck constant: 1.054 571 817 × 10⁻³⁴ J·s"),
        MathSymbol("qₑ", text = "e", calc = "qe", description = "Elementary charge: 1.602 176 634 × 10⁻¹⁹ C"),
        MathSymbol("mₑ", calc = "me", description = "Electron mass: 9.109 383 7139 × 10⁻³¹ kg"),
        MathSymbol("mₚ", calc = "mp", description = "Proton mass: 1.672 621 925 95 × 10⁻²⁷ kg"),
        MathSymbol("mₙ", calc = "mn", description = "Neutron mass: 1.674 927 500 56 × 10⁻²⁷ kg"),
        MathSymbol("u", calc = "u", description = "Atomic mass constant: 1.660 539 068 92 × 10⁻²⁷ kg"),
        MathSymbol("g", calc = "g", description = "Standard gravity: 9.806 65 m/s²"),
        MathSymbol("G", calc = "G", description = "Gravitational constant: 6.674 30 × 10⁻¹¹ N·m²/kg²"),
        MathSymbol("k", calc = "k", description = "Coulomb constant: 8.987 551 786 × 10⁹ N·m²/C²"),
        MathSymbol("ε₀", calc = "ε0", description = "Vacuum permittivity: 8.854 187 8188 × 10⁻¹² F/m"),
        MathSymbol("μ₀", calc = "μ0", description = "Vacuum permeability: 1.256 637 061 27 × 10⁻⁶ N/A²"),
        MathSymbol("k_B", text = "k_B", calc = "kB", description = "Boltzmann constant: 1.380 649 × 10⁻²³ J/K"),
        MathSymbol("N_A", text = "N_A", calc = "NA", description = "Avogadro constant: 6.022 140 76 × 10²³ mol⁻¹"),
        MathSymbol("R", calc = "R", description = "Gas constant: 8.314 462 618 J/(mol·K)"),
        MathSymbol("F", calc = "F", description = "Faraday constant: 96 485.332 12 C/mol"),
        MathSymbol("σ", calc = "σ", description = "Stefan–Boltzmann constant: 5.670 374 419 × 10⁻⁸ W/(m²·K⁴)"),
        MathSymbol("a₀", calc = "a0", description = "Bohr radius: 5.291 772 105 44 × 10⁻¹¹ m")))
