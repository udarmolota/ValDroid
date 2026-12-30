using System;
using System.Reflection;
using UnityEngine;

namespace ValDroid
{
    // Whether one of the game's text fields takes typing, for the on-screen keyboard: the overlay opens
    // it when a field becomes active (a tap on it, or a dialog that activates its own field, as the
    // sign text, the chat and the console do) and puts away a keyboard opened that way once the field
    // is done, as Zomdroid's TextFieldTap does for Project Zomboid.
    //
    // Valheim's fields are TextMeshPro's TMP_InputField (GuiInputField); a few older ones may be
    // UnityEngine.UI.InputField. Neither assembly is referenced by the bridge, so both are reached by
    // reflection: the UI's current selection, and that object's field, if it has one, "isFocused".
    // Checked every few frames; each change is logged once ("VALDROID text field: ...").
    internal static class TextFieldFocus
    {
        const int EveryFrames = 6;

        static bool s_Ready, s_Tried;
        static PropertyInfo s_Current;    // EventSystem.current
        static PropertyInfo s_Selected;   // EventSystem.currentSelectedGameObject
        static Type[] s_Fields;
        static PropertyInfo[] s_IsFocused;

        static int s_Frame;
        static bool s_Focused;

        internal static bool Tick()
        {
            if (++s_Frame < EveryFrames) return s_Focused;
            s_Frame = 0;
            if (!s_Tried) Setup();
            if (!s_Ready) return false;
            bool focused = false;
            string name = null;
            try
            {
                object system = s_Current.GetValue(null, null);
                var selected = system != null ? s_Selected.GetValue(system, null) as GameObject : null;
                if (selected != null)
                {
                    for (int i = 0; i < s_Fields.Length && !focused; i++)
                    {
                        if (s_Fields[i] == null) continue;
                        Component field = selected.GetComponent(s_Fields[i]);
                        if (field != null && (bool)s_IsFocused[i].GetValue(field, null))
                        {
                            focused = true;
                            name = selected.name;
                        }
                    }
                }
            }
            catch (Exception e)
            {
                s_Ready = false;
                Debug.Log("VALDROID text field: check failed (" + e.GetType().Name + ": " + e.Message + "), stopped");
                return s_Focused = false;
            }
            if (focused != s_Focused)
                Debug.Log(focused ? "VALDROID text field: " + name + " takes typing" : "VALDROID text field: none");
            return s_Focused = focused;
        }

        static void Setup()
        {
            s_Tried = true;
            try
            {
                var eventSystem = Type.GetType("UnityEngine.EventSystems.EventSystem, UnityEngine.UI");
                if (eventSystem == null)
                {
                    Debug.Log("VALDROID text field: EventSystem not found, keyboard on tap off");
                    return;
                }
                s_Current = eventSystem.GetProperty("current", BindingFlags.Public | BindingFlags.Static);
                s_Selected = eventSystem.GetProperty("currentSelectedGameObject", BindingFlags.Public | BindingFlags.Instance);
                s_Fields = new[]
                {
                    Type.GetType("TMPro.TMP_InputField, Unity.TextMeshPro"),
                    Type.GetType("UnityEngine.UI.InputField, UnityEngine.UI"),
                };
                s_IsFocused = new PropertyInfo[s_Fields.Length];
                bool any = false;
                for (int i = 0; i < s_Fields.Length; i++)
                {
                    if (s_Fields[i] == null) continue;
                    s_IsFocused[i] = s_Fields[i].GetProperty("isFocused", BindingFlags.Public | BindingFlags.Instance);
                    if (s_IsFocused[i] == null) s_Fields[i] = null;
                    else any = true;
                }
                s_Ready = s_Current != null && s_Selected != null && any;
                Debug.Log(s_Ready ? "VALDROID text field: watching (TMP " + (s_Fields[0] != null)
                                    + ", UI " + (s_Fields[1] != null) + ")"
                                  : "VALDROID text field: members not found, keyboard on tap off");
            }
            catch (Exception e)
            {
                Debug.Log("VALDROID text field: setup failed (" + e.GetType().Name + ": " + e.Message + ")");
            }
        }
    }
}
