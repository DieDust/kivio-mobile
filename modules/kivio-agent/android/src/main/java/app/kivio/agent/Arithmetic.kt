package app.kivio.agent

import java.math.BigDecimal

/** Shared exact result for a direct answer and for verifying a physical calculator. */
internal class Arithmetic private constructor(val formula:String,val answer:String) {
  val summary get()="$formula = $answer"
  companion object {
    // Accept only the model's structured arithmetic argument, never prose.
    private val pattern=Regex("""^([0-9]{1,9}(?:\.[0-9]{1,6})?)([+*/-])([0-9]{1,9}(?:\.[0-9]{1,6})?)$""")
    fun parse(raw:String):Arithmetic?{
      if(raw.length>128)return null
      val s=raw.replace(" ","").replace('×','*').replace('÷','/').replace('−','-')
      val (l,op,r)=pattern.matchEntire(s)?.destructured?:return null
      val a=BigDecimal(l)
      val b=BigDecimal(r)
      val value=when(op){
        "*" -> a*b
        "/" -> runCatching { a.divide(b) }.getOrNull()?:return null
        "+" -> a+b
        else -> a-b
      }
      if(value.precision()>14)return null
      return Arithmetic(l+op.replace("*","×").replace("/","÷")+r,value.stripTrailingZeros().toPlainString())
    }
  }
}
