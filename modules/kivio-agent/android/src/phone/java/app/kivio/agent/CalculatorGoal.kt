package app.kivio.agent

/** Only the observed equation can advance input. Never clear an unrelated calculation. */
internal class CalculatorGoal private constructor(val formula:String, private val answer:String) {
  val summary get()="$formula = $answer"
  fun target(apps:List<TargetApp>)=resolve(apps)
  private fun normalized(value:String)=value.replace(Regex("[\\s,，]"),"")
    .replace('−','-').replace('÷','/').replace('×','*').replace('x','*')
  private fun equivalent(s:String)=normalized(s).removePrefix("=").toBigDecimalOrNull()?.compareTo(answer.toBigDecimal())==0

  fun verified(page:ObservedPage,submitted:Boolean):Boolean {
    if(page.blocked || !submitted)return false
    if(page.app=="org.fossify.math" && normalized(page.mathInput)!=normalized(formula))return false
    return equivalent(page.mathResult) || equivalent(page.mathInput)
  }
  internal val keys get()=normalized(formula)
  internal fun entry(page:ObservedPage):String? {
    val text=if(page.app=="org.fossify.math")page.mathResult.ifBlank{return null} else page.mathInput
    val entry=normalized(text)
    return if(entry=="0" && !keys.startsWith('0'))"" else entry
  }
  fun next(page:ObservedPage):Decision? {
    if(page.blocked || page.app=="org.fossify.math" && page.mathInput.isNotBlank())return null
    val before=entry(page)?:return null
    val expected=keys
    if(!expected.startsWith(before))return null
    val key=expected.getOrNull(before.length)?:'='
    val names=when(key){
      '*' -> setOf("×","*","x","multiply","times","乘","乘以","op_mul","btn_mul")
      '/' -> setOf("÷","/","divide","除","除以","op_div","btn_div")
      '+' -> setOf("+","plus","add","加","op_add","btn_add")
      '-' -> setOf("-","−","minus","subtract","减","op_sub","btn_sub")
      '=' -> setOf("=","equals","equal","等于","eq","btn_equal")
      '.' -> setOf(".","decimal point","点","dec_point")
      else -> setOf(key.toString(),"digit_$key","btn_$key")
    }
    val hit=page.nodes.singleOrNull{node->node.kind=="tap" &&
      (node.key.lowercase() in names || node.label.lowercase().split(" · ").any{it in names})}?:return null
    return Decision("tap",hit.id,reason=if(key=='=')"equals" else "digit")
  }
  companion object {
    val packages=setOf("com.android.calculator2","com.google.android.calculator","com.miui.calculator",
      "com.sec.android.app.popupcalculator","com.oneplus.calculator","com.coloros.calculator","com.vivo.calculator","org.fossify.math")
    fun resolve(apps:List<TargetApp>)=apps.singleOrNull{it.defaultCalculator}
      ?:packages.firstNotNullOfOrNull{id->apps.singleOrNull{it.packageId==id}}
      ?:apps.singleOrNull{it.title=="计算器" || it.title.equals("Calculator",true)}
      ?:apps.singleOrNull{it.title.contains("计算器") || it.title.contains("Calculator",true)}
    fun formula(raw:String)=Arithmetic.parse(raw)?.let{CalculatorGoal(it.formula,it.answer)}
  }
}
