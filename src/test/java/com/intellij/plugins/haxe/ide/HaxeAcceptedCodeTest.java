package com.intellij.plugins.haxe.ide;

import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.plugins.haxe.HaxeToolkitLightFixtureTestCase;
import com.intellij.plugins.haxe.ide.inspections.resolve.HaxeUnresolvedSymbolInspection;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("Annotation: code the compiler accepts")
public class HaxeAcceptedCodeTest extends HaxeToolkitLightFixtureTestCase {

  @Override
  protected String getBasePath() {
    return "";
  }

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    myFixture.enableInspections(HaxeInspectionTestTools.semanticInspections(null));
    myFixture.enableInspections(HaxeUnresolvedSymbolInspection.class);
  }

  @Test
  @DisplayName("a prefix operator on another prefix operator")
  public void testNestedPrefixOperators() {
    assertAccepted(
      inFunction("Bool", "a:Bool, b:Bool", "return !!(a && b);"),
      inFunction("Bool", "x:Bool", "return !!x;"),
      inFunction("Bool", "x:Bool", "var y = !!x; return y;"),
      inFunction("Bool", "x:Bool", "return ! !x;"),
      inFunction("Bool", "x:Bool", "return !!!x;"),
      inFunction("Bool", "x:Int", "return !(-x == 0);"),
      inFunction("Int", "x:Int", "return - -x;"),
      inFunction("Int", "x:Int", "return ~~x;"),
      inFunction("Int", "x:Int", "return ~(~x);"),
      inFunction("Int", "x:Int", "return -~1;"),
      inFunction("Int", "i:Int", "return - ++i;"),
      inFunction("Bool", "x:Bool", "return !(!x);"),
      inFunction("Int", "x:Int", "return -(-x);"),
      inFunction("Int", "x:Int", "return -x;"),
      inFunction("Int", "x:Int", "var y = 1 - -x; return y;"),
      inFunction("Int", "i:Int", "return -i++;"));
  }

  @Test
  @DisplayName("a regex literal ending in an escaped backslash")
  public void testRegexEndingInEscapedBackslash() {
    assertAccepted(
      """
        class Main {
          static function main() {
            var a = ~/\\\\/g.replace("C:\\\\a\\\\b", "/");
            var b = ~/\\\\/g.replace("D:\\\\c\\\\d", "/");
            trace(a);
            trace(b);
          }
        }
        """,
      inFunction("EReg", "", "return ~/\\\\/;"),
      inFunction("EReg", "", "return ~/a\\\\/;"),
      inFunction("EReg", "", "return ~/\\\\\\\\/g;"),
      inFunction("EReg", "", "return ~/[\\\\]/g;"),
      inFunction("EReg", "", "return ~/[\\\\\\/]/g;"),
      inFunction("EReg", "", "return ~/\\\\x/g;"),
      inFunction("EReg", "", "return ~/\\x5c/g;"),
      inFunction("EReg", "", "return ~/a\\/b/g;"));
  }

  @Test
  @DisplayName("a brace-less method assigning a function with a statement body")
  public void testBracelessMethodAssigningStatementFunction() {
    assertAccepted(
      bracelessMethod("x = _ -> if (c) hit(1);"),
      bracelessMethod("x = _ -> if (c) hit(1) else hit(2);"),
      bracelessMethod("x = _ -> while (n < 1) hit(1);"),
      bracelessMethod("x = _ -> for (i in 0...1) hit(1);"),
      bracelessMethod("x = _ -> try hit(1) catch (e:Dynamic) hit(2);"),
      bracelessMethod("x = _ -> if (c) { hit(1); };"),
      bracelessMethod("x = _ -> { if (c) hit(1); }"),
      bracelessMethod("x = function(_) if (c) hit(1);"),
      bracelessMethod("{ x = _ -> if (c) hit(1); }"),
      bracelessMethod("x = _ -> { if (c) hit(1); };"),
      bracelessMethod("x = (_) -> (if (c) hit(1));"),
      bracelessMethod("x = _ -> hit(1);"),
      bracelessMethod("x = _ -> switch n { case _: hit(1); };"),
      bracelessMethod("if (c) hit(1);"),
      bracelessMethod("run(_ -> if (c) hit(1));"),
      "class Main { static function hit(n:Int) {} static function f(c:Bool):Int->Void return _ -> if (c) hit(1); }");
  }

  @Test
  @DisplayName("overriding a method a build macro adds to the parent")
  public void testOverrideOfMacroAddedMethod() {
    myFixture.addFileToProject("Builder.hx", "class Builder { public static macro function build() { return null; } }");
    assertAccepted(
      """
        @:build(Builder.build())
        class Base {
          public function new() {}
        }

        class Child extends Base {
          override public function Hello():String {
            return "child";
          }
        }

        class GrandChild extends Child {
          override public function Other():String {
            return "grandchild";
          }
        }
        """,
      """
        @:autoBuild(Builder.build())
        interface Built {}

        class Base implements Built {
          public function new() {}
        }

        class Child extends Base {
          override public function Hello():String {
            return "child";
          }
        }
        """);
    assertErrors(
      """
        class Base {
          public function new() {}
        }

        class Child extends Base {
          override public function Hello():String {
            return "child";
          }
        }
        """,
      "Overriding nothing");
    for (String declared : List.of("static function Hello():String return null;", "var Hello:String;")) {
      assertErrorsIncluding(
        """
          @:build(Builder.build())
          class Base {
            public function new() {}
            %s
          }

          class Child extends Base {
            override public function Hello():String {
              return "child";
            }
          }
          """.formatted(declared),
        "Overriding nothing");
    }
  }

  @Test
  @DisplayName("an import naming a type wins over a wildcard further down")
  public void testExplicitImportWinsOverLaterWildcard() {
    myFixture.addFileToProject("ranked/one/Ranked.hx", "package ranked.one; class Ranked { public var inOne:Int; public function new() {} }");
    myFixture.addFileToProject("ranked/two/Ranked.hx", "package ranked.two; class Ranked { public var inTwo:Int; public function new() {} }");
    myFixture.addFileToProject("ranked/one/Holder.hx", "package ranked.one; class Holder {} class Ranked { public var inOne:Int; public function new() {} }");
    for (String imports : List.of("import ranked.one.Ranked; import ranked.two.*;",
                                  "import ranked.two.*; import ranked.one.Ranked;",
                                  "import ranked.two.Ranked; import ranked.one.Ranked;")) {
      assertAccepted(
        imports + " class Main { static function f():ranked.one.Ranked { return new Ranked(); } }",
        imports + " class Main { static function f(r:Ranked):Int { return r.inOne; } }",
        imports + " class Main extends Ranked { function f():Int { return inOne; } }");
    }
    assertAccepted("import ranked.one.Holder.Ranked; import ranked.two.*; class Main { static function f(r:Ranked):Int { return r.inOne; } }",
                   "import ranked.one.*; import ranked.two.*; class Main { static function f(r:Ranked):Int { return r.inTwo; } }");
    myFixture.addFileToProject("import.hx", "import ranked.one.Ranked;");
    assertAccepted("import ranked.two.*; class Main { static function f(r:Ranked):Int { return r.inOne; } }",
                   "import ranked.two.Ranked; class Main { static function f(r:Ranked):Int { return r.inTwo; } }");
  }

  @Test
  @DisplayName("subclasses unify to their parent with its type arguments")
  public void testSubclassesUnifyWithTheParentsTypeArguments() {
    String classes = """
      class Box<T> { public function new() {} }
      class IntBox extends Box<Int> {}
      class IntBox2 extends Box<Int> {}
      class Main { static function f(b:Bool):%s { %s } }
      """;
    assertAccepted(classes.formatted("Box<Int>", "return b ? new IntBox() : new IntBox2();"),
                   classes.formatted("Array<Box<Int>>", "return [new IntBox(), new IntBox2()];"));
    assertErrorsIncluding(classes.formatted("Box<String>", "return b ? new IntBox() : new IntBox2();"),
                          "Incompatible type: Box<Int> should be Box<String>");
    assertErrorsIncluding(classes.formatted("Array<Box<String>>", "return [new IntBox(), new IntBox2()];"),
                          "Incompatible type: Array<Box<Int>> should be Array<Box<String>>");
  }

  @Test
  @DisplayName("a cast as a parameter's default value")
  public void testCastAsDefaultArgument() {
    assertAccepted(
      withDefaultArgument("s:String = cast \"text\""),
      withDefaultArgument("s:String = cast 1"),
      withDefaultArgument("s:String = cast Fmt.TEXT"),
      withDefaultArgument("s:Int = cast 1.0"),
      withDefaultArgument("s:String = (cast Fmt.TEXT)"),
      withDefaultArgument("s:String = #if flash \"text\" #else (cast Fmt.TEXT) #end"),
      withDefaultArgument("s:String = #if flash \"text\" #else \"other\" #end"),
      withDefaultArgument("s:String = (\"text\")"),
      withDefaultArgument("s:Fmt = Fmt.TEXT"),
      withDefaultArgument("s:String = K"),
      withDefaultArgument("s:Int = cast (1 + 2)"),
      withDefaultArgument("s:Int = cast (true ? 1 : 2)"),
      withDefaultArgument("s:String = 'text'"),
      withDefaultArgument("s:Int = (1 : Int)"),
      withDefaultArgument("s:Int = 1 + 2"));
    for (String notConstant : List.of("make()", "cast make()", "(cast make())", "cast function() {}", "cast () -> {}",
                                      "cast switch 1 { case _: 2; }", "cast 'a${make()}'", "'a${make()}'")) {
      assertErrorsIncluding(withDefaultArgument("s:String = " + notConstant), "Default argument value should be constant");
    }
    assertErrors(withDefaultArgument("s:Int = cast(1, Int)"), "Parameter default type should be constant but was Int");
  }

  @Test
  @DisplayName("arithmetic on constants as a parameter's default value")
  public void testArithmeticAsDefaultArgument() {
    String constants = "class Time { public static inline final DAY = 24; public static inline final ON = true; }\n";
    for (String constant : List.of("Int = 3 * Time.DAY + 4 * 2", "Int = -Time.DAY", "Int = 5 | Time.DAY", "Bool = !Time.ON",
                                   "Bool = Time.DAY == 4", "Bool = false && Time.ON", "Float = 1 / 3", "Int = Time.ON ? 1 : 2")) {
      assertAccepted(constants + withDefaultArgument("s:" + constant));
    }
    assertErrorsIncluding(constants + withDefaultArgument("s:Int = 3 * make().length"), "Default argument value should be constant");
    assertErrorsIncluding(constants + withDefaultArgument("s:String = 'a' + 'b'"), "Parameter default type should be constant but was String");
  }

  @Test
  @DisplayName("null as the default of a basic type's parameter")
  public void testNullAsDefaultArgument() {
    assertEquals(List.of(), hintsIn("class Main { static function f(x:Float = null, ?y:Int = null) { trace(x, y); } }", "On static platforms"));
    assertEquals(List.of("On static platforms, null can't be used as basic type Float"),
                 hintsIn("class Main { static function f() { var x:Float = null; trace(x); } }", "On static platforms"));
  }

  @Test
  @DisplayName("an operator on the value a macro call returns")
  public void testOperatorOnAMacroCall() {
    String source = """
      class Pick { public static macro function first(a:haxe.macro.Expr, b:haxe.macro.Expr):haxe.macro.Expr { return a; } }
      class Main { static function f(on:Bool, d:Dynamic) { if (on && %s) trace(1); } }
      """;
    assertEquals(List.of(), hintsIn(source.formatted("Pick.first(true, false)"), "Applying"));
    assertEquals(1, hintsIn(source.formatted("d"), "Applying").size());
  }

  @Test
  @DisplayName("a map inside a structure inside an array comprehension")
  public void testMapInsideAnArrayComprehension() {
    String rows = """
      class Main {
        static function of(rows:Array<{values:Map<String, Int>, ?off:Bool}>):Int { return rows.length; }
        static function f():Int { return of(%s); }
      }
      """;
    assertAccepted(
      rows.formatted("[for (i in 0...3) {values: ['a' => i, 'b' => 1]}]"),
      rows.formatted("[for (i in 0...3) {values: ['a' => i], off: true}]"),
      rows.formatted("[for (i in 0...3) if (i > 1) {values: ['a' => i]}]"),
      "class Main { static function f():Map<Int, Map<String, Int>> { return [for (i in 0...3) i => ['a' => i]]; } }",
      "class Main { static function f():Array<Map<String, Int>> { return [for (i in 0...3) ['a' => i]]; } }",
      "class Main { static function f():Map<Int, Array<Map<String, Int>>> { return [1 => [['a' => 1]], 2 => []]; } }");
  }

  @Test
  @DisplayName("an enum value returned by a lambda whose return type is known")
  public void testEnumValueReturnedByALambda() {
    myFixture.addFileToProject("paint/Shade.hx", "package paint; enum Shade { Dark; Light; }");
    myFixture.addFileToProject("paint/Tone.hx", "package paint; enum abstract Tone(Int) { var Warm = 1; var Cold = 2; }");
    String lambda = """
      class Main {
        static function shade(pick:Int->paint.Shade):Void {}
        static function tone(pick:Int->paint.Tone):Void {}
        static function f(shades:Map<Int, paint.Shade>):Int { %s return 1; }
      }
      """;
    assertAccepted(
      lambda.formatted("shade(i -> Dark);"),
      lambda.formatted("shade(i -> i > 1 ? Dark : Light);"),
      lambda.formatted("shade(i -> shades != null && shades.exists(i) ? shades.get(i) : Light);"),
      lambda.formatted("shade(i -> { return Dark; });"),
      lambda.formatted("shade(function(i) { return Dark; });"),
      lambda.formatted("shade(function(i) return Dark);"),
      lambda.formatted("tone(i -> Warm);"),
      lambda.formatted("tone(i -> { if (i > 1) return Cold; return Warm; });"));
    assertEquals(List.of("Unresolved symbol"), hintsIn(lambda.formatted("shade(i -> Warm);"), "Unresolved symbol"));
  }

  @Test
  @DisplayName("an enum value next to null in a case")
  public void testEnumValueNextToNullInACase() {
    myFixture.addFileToProject("paint/Shade.hx", "package paint; enum Shade { Dark; Light; Tinted(by:Int); }");
    String match = "class Main { static function f(v:Null<paint.Shade>):Int { return switch v { %s } } }";
    assertAccepted(
      match.formatted("case Tinted(i): i; case null | Dark: 1; case Light: 2;"),
      match.formatted("case Tinted(i): i; case Dark | null: 1; case Light: 2;"),
      match.formatted("case null | Dark | Light: 1; case Tinted(i): i;"),
      match.formatted("case Dark: 1; case Light: 2; case _: 3;"),
      match.formatted("case null: 1; case Dark: 2; case _: 3;"));
    assertEquals(List.of("Unresolved symbol"), hintsIn(match.formatted("case null | Nope: 1; case _: 2;"), "Unresolved symbol"));
  }

  @Test
  @DisplayName("a dollar sign in double quotes hints at interpolation only before a name in scope")
  public void testDollarNameInDoubleQuotes() {
    String text = "class Main { var own:Int; function f(par:Int) { var local = 1; trace(%s); } }";
    String hint = "An expression that contains string interpolation should be wrapped with single-quotes.";
    for (String accepted : List.of("\"$schema\"", "\"{\\\"$ref\\\": 1}\"", "\"$$local\"")) {
      assertEquals(List.of(), hintsIn(text.formatted(accepted), hint), accepted);
    }
    for (String mistaken : List.of("\"$local\"", "\"$par\"", "\"$own\"", "\"$schema and $local\"", "\"${local + 1}\"")) {
      assertEquals(List.of(hint), hintsIn(text.formatted(mistaken), hint), mistaken);
    }
    String inherited = "class Base { var kept:Int; } class Main extends Base { function f(all:Array<Int>) { all.map(x -> { trace(%s); return x; }); } }";
    for (String mistaken : List.of("\"$kept\"", "\"$x\"")) {
      assertEquals(List.of(hint), hintsIn(inherited.formatted(mistaken), hint), mistaken);
    }
    assertEquals(List.of(), hintsIn(inherited.formatted("\"$other\""), hint));
  }

  @Test
  @DisplayName("an enum value needs no import wherever the compiler passes the expected type")
  public void testEnumValueWhereItsTypeIsExpected() {
    myFixture.addFileToProject("paint/Shade.hx", "package paint; enum Shade { Dark; Light; Tinted(by:Int); }");
    myFixture.addFileToProject("paint/Tone.hx", "package paint; enum abstract Tone(Int) { var Low = 1; static public function parse():Tone return Low; }");
    String text = """
      using Main.Ext;
      class Ext { public static function tint(n:Int, pick:Int->paint.Shade):Void {} }
      typedef Shades = Iterable<paint.Shade>;
      typedef Listener = paint.Shade->Void;
      abstract Wrapped(paint.Shade) from paint.Shade {}
      abstract Either(Dynamic) from paint.Shade from Int {}
      class Main {
        static function shade(pick:Int->paint.Shade):Void {}
        static function named(shades:Dynamic<paint.Shade>):Void {}
        static function f(c:Bool, n:Int, v:paint.Shade, ?told:paint.Shade->Void, ?heard:Listener):Void { %s }
      }
      """;
    assertAccepted(Stream.of(
      "var f:Int->paint.Shade = i -> Dark;",
      "var f:Int->paint.Shade = null; f = i -> Light;",
      "var a:Array<paint.Shade> = [for (i in 0...3) Dark];",
      "var a:Array<paint.Shade> = [for (i in 0...3) if (i > 1) Dark else Light];",
      "var a:Array<paint.Shade> = [while (n-- > 0) Dark];",
      "var a:Array<paint.Shade> = [for (i in 0...3) { trace(i); Dark; }];",
      "var a:Array<paint.Shade> = [c ? Dark : Light];",
      "var a:Array<Array<paint.Shade>> = [[Dark]];",
      "var a:Iterable<paint.Shade> = [Dark, Light];",
      "var a:Map<String, Array<paint.Shade>> = ['a' => [Dark]];",
      "var a:{s:Array<paint.Shade>} = {s: [Dark]};",
      "shade(i -> { Dark; });",
      "shade(i -> if (i > 1) Dark else Light);",
      "shade(i -> switch (i) { case 1: Dark; default: { Light; } });",
      "n.tint(i -> Dark);",
      "var g = shade; g(i -> Dark);",
      "trace((Dark : paint.Shade));",
      "v = c ? Dark : throw 'x';",
      "v = try Dark catch (e:Dynamic) Light;",
      "v = { trace(1); Dark; };",
      "told(Dark); heard(Light);",
      "var a:Shades = [Dark]; var b:Null<Iterable<paint.Shade>> = [Light];",
      "var a:Array<paint.Shade> = []; a[0] = Dark;",
      "var a:Wrapped = Dark;",
      "named({a: Dark});",
      "var g = function() { if (n == 0) return null; if (c) return paint.Shade.Light; return Dark; };",
      "var a:paint.Tone = Low;",
      "v = Tinted(1);").map(text::formatted).toArray(String[]::new));
    for (String rejected : List.of("shade(function(i) { Dark; });", "for (i in 0...3) Dark;", "shade(i -> { Dark; Light; });", "trace(cast(Dark, paint.Shade));",
                                   "var a:Map<Int, paint.Shade> = new Map(); a[1] = Dark;", "var a:Either = Dark;",
                                   "var g = function() { if (c) return Dark; return paint.Shade.Light; };",
                                   "var g = function() { if (c) return null; return Dark; };")) {
      assertEquals(List.of("Unresolved symbol"), hintsIn(text.formatted(rejected), "Unresolved symbol"), rejected);
    }
    assertEquals(List.of("Unresolved type"), hintsIn(text.formatted("var a:paint.Tone = parse();"), "Unresolved"));
  }

  @Test
  @DisplayName("a branch that throws or returns has no say in the type of the expression")
  public void testTypeOfAnExpressionWithAThrowingBranch() {
    String text = "class Main { static function f(c:Bool, n:Int, m:Map<Int, Int>):Void { var k = %s; trace(k < n); } }";
    assertAccepted(Stream.of(
      "c ? m.get(1) : throw 'x'",
      "c ? throw 'x' : m.get(1)",
      "if (c) m.get(1) else throw 'x'",
      "if (c) { trace(1); return; } else n",
      "try m.get(1) catch (e:Dynamic) throw e",
      "m.get(1) ?? throw 'x'").map(text::formatted).toArray(String[]::new));
  }

  @Test
  @DisplayName("import pack.* brings types, not the values of the enums in the package")
  public void testPackageWildcardBringsNoEnumValues() {
    myFixture.addFileToProject("paint/Kind.hx", """
      package paint;
      enum abstract Kind(Int) { var String = 1; var Plain = 2; public static final first:Kind = Plain; }
      """);
    myFixture.addFileToProject("paint/Tint.hx", "package paint; abstract Tint(Int) { public static function mix():Int return 1; }");
    myFixture.addFileToProject("paint/Shade.hx", "package paint; enum Shade { Array; Dark; }");
    String use = "import %s; class Main { static function f() { trace(%s); } }";
    assertAccepted(
      use.formatted("paint.*", "String.fromCharCode(65)"),
      use.formatted("paint.*", "new Array<Int>()"),
      use.formatted("paint.*", "Shade.Dark"),
      use.formatted("paint.Kind", "Plain"),
      use.formatted("paint.Kind.*", "Plain"),
      use.formatted("paint.Kind.*", "first"),
      use.formatted("paint.Tint.*", "mix()"),
      use.formatted("paint.Shade", "Dark"),
      use.formatted("paint.Shade.*", "Dark"));
    assertEquals(List.of("Unresolved symbol"), hintsIn(use.formatted("paint.*", "Dark"), "Unresolved symbol"));
    assertEquals(List.of("Unresolved symbol"), hintsIn(use.formatted("paint.*", "Plain"), "Unresolved symbol"));
  }

  private List<String> hintsIn(String source, String start) {
    myFixture.configureByText("Main.hx", source);
    return myFixture.doHighlighting().stream()
      .map(HighlightInfo::getDescription)
      .filter(description -> description != null && description.startsWith(start))
      .toList();
  }

  @Test
  @DisplayName("words in a metadata argument that name nothing")
  public void testWordsInAMetadataArgument() {
    myFixture.addFileToProject("Names.hx", "class Names { public static var type:Int; public static function hide():Void {} }");
    assertAccepted("class Main { @:meta(Event(name='change', type='events.Event')) @:dox(hide) static function main() {} }");
  }

  @Test
  @DisplayName("a constrained type parameter inferred from the expected type")
  public void testConstrainedTypeParameterFromExpectedType() {
    assertAccepted(
      constrained("use(find(\"a\"));"),
      constrained("o.method(find(\"a\"));"),
      constrained("leaves.push(find(\"a\"));"),
      constrained("fn(find(\"a\"));"),
      constrained("var l:Leaf = same(find(\"a\"));"),
      constrained("var a:Array<Leaf> = [find(\"a\")];"),
      constrained("use((find(\"a\") : Leaf));"),
      constrained("var l = (find(\"a\") : Leaf); use(l);"),
      constrained("use(any(\"a\"));"),
      constrained("(any(\"1\") : String).length;"),
      constrained("var l:Leaf = find(\"a\");"),
      constrained("new Holder(find(\"a\"));"),
      constrained("takesBase(find(\"a\"));"),
      constrained("use(same(new Leaf()));"),
      constrained("var l:Leaf = true ? find(\"a\") : null;"),
      constrained("use(cast find(\"a\"));"));
    assertErrors(constrained("takesString(find(\"a\"));"), "Type mismatch (Expected: 'String' got: 'Base')");
    assertErrors(constrained("var n:Array<Int> = [find(\"a\")];"), "Incompatible type: Array<T:Base> should be Array<Int>");
    assertErrors(constrained("(find(\"a\") : String);"), "Statement of type 'T:Base' does not unify with asserted type 'String.'");
    assertErrorsIncluding(constrained("function g<G:Base>(v:G) { use(v); }"), "Type mismatch (Expected: 'Leaf' got: 'Base')");
    assertErrorsIncluding(constrained("function g<G:Base>(v:G) { use(same(v)); }"), "Type mismatch (Expected: 'Leaf' got: 'Base')");
  }

  @Test
  @DisplayName("EnumValue.match on a call receiver, without importing the enum's constructors")
  public void testEnumMatchOnCallReceiver() {
    addOptionToStd();
    assertAccepted(
      enumMatch("Type.typeof(v).match(TFunction)"),
      enumMatch("Type.typeof(v).match(TClass(_))"),
      enumMatch("Type.typeof(v).match(TClass(String))"),
      enumMatch("vt(v).match(TFunction)"),
      enumMatch("(Type.typeof(v) : Type.ValueType).match(TFunction)"),
      enumMatch("opt(v).match(None)"),
      enumMatch("Type.typeof(v).match(_)"),
      enumMatch("k.match(_)"),
      enumMatch("(Type.typeof(v)).match(TFunction)"),
      enumMatch("Type.typeof(v).match(TFunction | TObject)"),
      enumMatch("Type.typeof(v).match(Type.ValueType.TFunction)"),
      enumMatch("get(v).match(KA)"),
      enumMatch("o.match(None)"),
      enumMatch("switch Type.typeof(v) { case TFunction: true; case _: false; }"),
      "import Type.ValueType;\n" + enumMatch("Type.typeof(v).match(TFunction)"));
    assertErrors(enumMatch("Type.typeof(v).match(Nope)"), "Unrecognized pattern");
    assertErrors(enumMatch("k.match(Nope)"), "Unrecognized pattern");
  }

  @Test
  @DisplayName("a local variable named like a value of the expected enum")
  public void testLocalVariableWinsOverAnExpectedEnumValue() {
    String source = """
      enum Side {
        Left;
        Right;
      }

      class Main {
        static function take(side:Side):Void {}

        static function test(Left:%s):Void {
          take(Left);
        }
      }
      """;
    assertAccepted(source.formatted("Side"));
    assertErrors(source.formatted("Int"), "Type mismatch (Expected: 'Side' got: 'Int')");
  }

  @Test
  @DisplayName("a function ending in a loop that never completes")
  public void testInfiniteLoopNeedsNoReturn() {
    assertAccepted(
      inFunction("Int", "n:Int", "while (true) { if (n > 3) return n; n++; }"),
      inFunction("Int", "n:Int", "while (true) { return n; }"),
      inFunction("Int", "n:Int", "while (true) return n;"),
      inFunction("Int", "n:Int", "while (true) { switch n { case 5: return n; case _: n++; } }"),
      inFunction("Int", "n:Int", "do { if (n > 3) return n; n++; } while (true);"),
      inFunction("Int", "n:Int", "while (true) { if (n > 3) throw \"x\"; n++; }"),
      inFunction("Int", "n:Int", "while (true) { if (n > 3) return n; n++; } return -1;"),
      inFunction("Int", "n:Int", "while (true) { for (i in 0...n) { break; } if (n > 3) return n; n++; }"),
      inFunction("Int", "n:Int", "while (true) { if (n > 3) return n; n++; } throw \"unreachable\";"),
      inFunction("Int", "n:Int", "while (true) { if (n > 3) break; n++; } return n;"),
      inFunction("Int", "n:Int", "throw \"x\";"),
      inFunction("Int", "n:Int", "if (n > 3) return 1; else throw \"x\";"));
    assertErrors(inFunction("Int", "n:Int", "while (true) { if (n > 3) break; n++; }"), "Missing return statement");
    assertErrors(inFunction("Int", "n:Int", "while (true) { switch n { case 5: break; case _: n++; } }"), "Missing return statement");
    assertErrors(inFunction("Int", "n:Int", "do { if (n > 3) break; n++; } while (true);"), "Missing return statement");
    assertErrors(inFunction("Int", "n:Int", "while (!false) { return n; }"), "Missing return statement");
    assertErrors(inFunction("Int", "n:Int", "while ((true)) { if (n > 3) return n; n++; }"), "Missing return statement");
    assertErrors(inFunction("Int", "n:Int", "do { if (n > 3) return n; n++; } while ((true));"), "Missing return statement");
    assertErrors(inFunction("Int", "n:Int", "while (n < 3) { return n; }"), "Missing return statement");
  }

  @Test
  @DisplayName("Std.downcast to a generic type")
  public void testDowncastToGenericType() {
    assertAccepted(
      downcast("var p:Pair<Int, String> = Std.downcast(make(), Pair);"),
      downcast("var p:Pair<Int, String> = null; p = Std.downcast(make(), Pair);"),
      downcast("var p = Std.downcast(make(), Pair); p.key();"),
      downcast("var p:Pair<Int, String> = cast Std.downcast(make(), Pair);"),
      downcast("var p:PairImpl<Int, String> = Std.downcast(make(), PairImpl);"),
      downcast("var b:SubBox<Int> = Std.downcast(box(), SubBox);"));
  }

  @Test
  @DisplayName("a class of a wildcard import used as a value")
  public void testWildcardImportedClassAsValue() {
    assertAccepted(
      wildcardImport("Std.downcast(o, StringMap) != null;"),
      wildcardImport("Std.isOfType(o, StringMap);"),
      wildcardImport("trace(IntMap);"),
      wildcardImport("var k:Class<Dynamic> = IntMap;"),
      wildcardImport("var k = IntMap;"),
      wildcardImport("Type.createInstance(IntMap, []);"),
      wildcardImport("Type.getClassName(IntMap);"),
      wildcardImport("var l:StringMap<Int> = null;"),
      wildcardImport("new StringMap<Int>();"),
      wildcardImport("ArraySort.sort([1], (a, b) -> a - b);"));
  }

  @Test
  @DisplayName("types imported under #if macro in a macro function's signature")
  public void testMacroGuardedImport() {
    assertAccepted(
      macroFunction("#if macro\nimport haxe.macro.Expr;\n#end", "return body;"),
      macroFunction("#if (macro || display)\nimport haxe.macro.Expr;\n#end", "return body;"),
      macroFunction("#if macro\nimport haxe.macro.Expr;\n#end", "return macro 1;"),
      macroFunction("import haxe.macro.Expr;", "return body;"));
    myFixture.addFileToProject("Picker.hx", """
      #if macro
      import haxe.macro.Expr;
      #end

      class Picker {
        public static macro function pick(a:Expr, b:Expr):Expr {
          return macro $a && $b;
        }
      }
      """);
    assertAccepted(
      inFunction("Bool", "flag:Bool", "return flag && Picker.pick(true, false);"),
      inFunction("Bool", "", "return Picker.pick(true, false);"),
      inFunction("Bool", "flag:Bool", "return flag && (Picker.pick(true, false) : Bool);"),
      inFunction("Bool", "", "var v:Bool = Picker.pick(true, false); return v;"),
      inFunction("Bool", "", "return !Picker.pick(true, false);"));
  }

  @Test
  @DisplayName("a type that does not exist is reported as unresolved, not as incompatible with itself")
  public void testUnknownTypeIsUnresolvedNotIncompatible() {
    String source = "class Main { static function f(a:Nope):Nope { return a; } }";
    assertErrors(source);
    long unresolved = myFixture.doHighlighting().stream().filter(info -> "Unresolved symbol".equals(info.getDescription())).count();
    assertEquals(2, unresolved, "both uses of the type are marked");
  }

  private static String inFunction(String returnType, String parameters, String body) {
    return "class Main {\n  static function f(" + parameters + "):" + returnType + " {\n    " + body + "\n  }\n}\n";
  }

  private static String bracelessMethod(String body) {
    return """
      class Main {
        static var x:Int->Void;
        static var c:Bool = true;
        static var n:Int = 0;

        static function a():Void
          %s

        static function hit(v:Int):Void {
          n = v;
        }

        static function run(callback:Int->Void):Void {
          callback(1);
        }
      }
      """.formatted(body);
  }

  private static String withDefaultArgument(String parameter) {
    return """
      enum abstract Fmt(Int) {
        var TEXT = 1;
      }

      class Main {
        static inline var K:String = "k";

        static function make():String {
          return "made";
        }

        static function f(%s):Void {
          trace(s);
        }
      }
      """.formatted(parameter);
  }

  private static String constrained(String statement) {
    return """
      class Base {
        public function new() {}
      }

      class Leaf extends Base {
        public var tag = "leaf";
      }

      class Holder {
        public function new(leaf:Leaf) {}
        public function method(leaf:Leaf):String return leaf.tag;
      }

      class Main {
        static function find<T:Base>(name:String):T {
          return cast new Leaf();
        }

        static function any<T>(name:String):T {
          return cast name;
        }

        static function same<T:Base>(v:T):T {
          return v;
        }

        static function use(leaf:Leaf):String {
          return leaf.tag;
        }

        static function takesBase(base:Base):Void {}

        static function takesString(text:String):Void {}

        static function test(o:Holder, leaves:Array<Leaf>, fn:Leaf->String):Void {
          %s
        }
      }
      """.formatted(statement);
  }

  private void addOptionToStd() {
    myFixture.addFileToProject("haxe/ds/Option.hx", "package haxe.ds;\nenum Option<T> { Some(v:T); None; }");
  }

  private static String enumMatch(String expression) {
    return """
      enum Kind {
        KA;
        KB(v:Int);
      }

      class Main {
        static function vt(v:Dynamic):Type.ValueType return Type.typeof(v);

        static function opt(v:Dynamic):haxe.ds.Option<Int> return Some(1);

        static function get(v:Dynamic):Kind return KA;

        static function test(v:Dynamic, k:Kind, o:haxe.ds.Option<Int>):Bool {
          return %s;
        }
      }
      """.formatted(expression);
  }

  private static String downcast(String statement) {
    return """
      interface Pair<K, V> {
        function key():K;
      }

      class PairImpl<K, V> implements Pair<K, V> {
        var k:K;

        public function new(k:K) {
          this.k = k;
        }

        public function key():K {
          return k;
        }
      }

      class Box<T> {
        public function new() {}
      }

      class SubBox<T> extends Box<T> {}

      class Main {
        static function make():Pair<Int, String> {
          return new PairImpl<Int, String>(1);
        }

        static function box():Box<Int> {
          return new SubBox<Int>();
        }

        static function test():Void {
          %s
        }
      }
      """.formatted(statement);
  }

  private static String wildcardImport(String statement) {
    return "import haxe.ds.*;\n\nclass Main {\n  static function test(o:Dynamic):Void {\n    " + statement + "\n  }\n}\n";
  }

  private static String macroFunction(String imports, String body) {
    return imports + "\n\nclass Main {\n  public static macro function pick(body:Expr):Expr {\n    " + body + "\n  }\n}\n";
  }

  private void assertAccepted(String... sources) {
    StringBuilder rejected = new StringBuilder();
    for (String source : sources) {
      List<String> errors = errorsIn(source);
      for (HighlightInfo info : myFixture.doHighlighting()) {
        if ("Unresolved symbol".equals(info.getDescription())) errors.add(info.getDescription() + ": " + info.getText());
      }
      if (errors.isEmpty()) continue;
      rejected.append(source).append("  => ").append(errors).append("\n\n");
    }
    assertEquals("", rejected.toString());
  }

  private void assertErrors(String source, String... expected) {
    assertEquals(List.of(expected), errorsIn(source), source);
  }

  private void assertErrorsIncluding(String source, String expected) {
    List<String> errors = errorsIn(source);
    assertTrue(errors.contains(expected), source + " => " + errors);
  }

  private List<String> errorsIn(String source) {
    myFixture.configureByText("Main.hx", source);
    List<String> errors = new ArrayList<>();
    for (HighlightInfo info : myFixture.doHighlighting(HighlightSeverity.ERROR)) {
      errors.add(info.getDescription());
    }
    return errors;
  }
}
