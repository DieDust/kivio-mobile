package app.kivio.agent

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo as Node
import app.kivio.agent.ContactSection.Entry
import app.kivio.agent.ContactSection.Label

/** One observation only. Bind text to its actual clickable ancestor during
 * traversal. A neighbouring/overlaid row with matching bounds is not proof. */
internal class ContactTree {
  companion object {
    private val inputs=setOf("EditText","Switch","SwitchCompat","SwitchMaterial","MaterialSwitch","ToggleButton",
      "CheckBox","RadioButton","SeekBar","RatingBar","Spinner","NumberPicker")
    private fun Node.control()=isEditable || isCheckable || isContextClickable || isPassword ||
      rangeInfo!=null || className?.toString()?.substringAfterLast('.') in inputs

    // A virtual accessibility provider may publish the standard CLICK
    // action without also setting the clickable flag. Custom actions,
    // long-click, focus and selection alone never qualify.
    private fun Node.offersClick()=isClickable || actionList.any{it.id==Node.ACTION_CLICK}
    fun canOpen(node:Node)=node.isEnabled && !node.isScrollable && !node.control() && node.offersClick()
  }

  private val parts=mutableListOf<Pair<Node,Node?>>()
  var feedback=SearchFeedback.UNKNOWN
    private set
  fun visit(node:Node,parent:Node?):Node?{
    // The label may be a disabled child of an enabled clickable row.
    // A checkbox or an editor is instead a separate interaction boundary.
    val owner=if(node.offersClick() || node.control() || node.isScrollable && parent!=null)node else parent
    if(!node.isEditable && (node==owner || !node.text.isNullOrBlank() || !node.contentDescription.isNullOrBlank() ||
        node.className?.toString()?.endsWith("ProgressBar")==true))
      parts.add(node to owner)
    return owner
  }

  fun read(search:Node,viewport:Rect):ContactSection.Results<Node>{
    val signals=SearchFeedback.Signals()
    val field=Rect().also{search.getBoundsInScreen(it)}
    val entries=mutableListOf<Entry<Node>>()
    val rows=linkedMapOf<Node,MutableList<Label>>()
    val rect=Rect()
    for((node,owner) in parts){
      node.getBoundsInScreen(rect)
      if(rect.isEmpty || rect.top<field.bottom || !Rect.intersects(rect,viewport))continue
      val description=node.contentDescription?.toString().orEmpty()
      // A negative type badge in a description still vetoes a text match.
      val text=node.text?.toString()?.takeIf{it.isNotBlank()}?:description
      val excluded=text!=description && description.lineSequence().any(ContactSection::nonContact)
      val role=node.className?.toString()?.substringAfterLast('.')
      val standalone=owner==null && node.childCount==0 && node.collectionItemInfo==null &&
        viewport.contains(rect) && !node.isLongClickable
      signals.see(role,text,standalone)
      if(standalone && role=="TextView" && SearchFeedback.Signals().apply{
          see(role,text,true)
        }.result(false)!=SearchFeedback.UNKNOWN)continue
      if(text.isBlank() && role=="ProgressBar" && owner==null)continue
      val label=Label(text,rect.left,rect.top,rect.right,rect.bottom,android.os.Build.VERSION.SDK_INT>=28 && node.isHeading,
        role=="ImageView" || role=="ImageButton",excluded,description.takeUnless{it==text}.orEmpty())
      when {
        owner==null->entries.add(Entry(null,label,listOf(label)))
        owner==node && canOpen(node) && rect.height()<=viewport.height()/4->rows[node]=mutableListOf(label)
        owner in rows->rows.getValue(owner).add(label)
        // An oversized or disabled wrapper can still expose section labels.
        // Keep these observations without assigning the wrapper as a row.
        text.isNotBlank() && (ContactSection.boundary(text)==false || !owner.control() && owner.isEnabled)->
          entries.add(Entry(null,label,listOf(label)))
      }
    }
    for((owner,labels) in rows){
      val box=labels.first()
      // Keep the container description independent of the visible text runs.
      // Sometimes only a subtitle or clock has a textual child node.
      val children=labels.drop(1)
      if(box.icon && children.isEmpty() && box.right-box.left<=2*box.height &&
          ContactSection.boundary(box.text,box.heading)==null)continue
      val words=if(children.isEmpty())listOf(box) else children
      entries.add(Entry(owner,box,words))
    }
    val area=Label("",viewport.left,maxOf(field.bottom,viewport.top),viewport.right,viewport.bottom)
    val result=ContactSection.scan(entries,area)
    feedback=signals.result(result.contacts.isNotEmpty() || result.hasUnreadableContacts || rows.isNotEmpty())
    return result
  }
}
