package com.intellij.plugins.haxe.ide;

import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.plugins.haxe.HaxeToolkitLightFixtureTestCase;
import com.intellij.plugins.haxe.ide.inspections.resolve.HaxeUnresolvedSymbolInspection;
import com.intellij.psi.PsiFile;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DisplayName("Annotation: unresolved symbols")
public class HaxeUnresolvedSymbolTest extends HaxeToolkitLightFixtureTestCase {

  private static final String UNRESOLVED = "Unresolved symbol";
  private static final String MAY_BE_GENERATED = "Unresolved symbol (compile-time macros used)";

  @Override
  protected String getBasePath() {
    return "";
  }

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    myFixture.enableInspections(HaxeUnresolvedSymbolInspection.class);
  }

  @Test
  @DisplayName("members of a Dynamic value are not reported")
  public void testMembersOfDynamic() {
    assertMarked(inFunction("d:Dynamic", "trace(d.a); trace(d.a.b.c); d.set = 1; d.call(1).then.more();"));
    assertMarked(inFunction("list:Array<Dynamic>", "trace(list[0].name); for (entry in list) trace(entry.name);"));
    assertMarked(inFunction("d:Null<Dynamic>", "trace(d.a);"));
    assertMarked("typedef Json = Dynamic;\n" + inFunction("d:Json", "trace(d.a);"));
    assertMarked(inFunction("", "try { trace(1); } catch (e:Dynamic) { trace(e.message); }"));
  }

  @Test
  @DisplayName("members of a value without a known type are not reported")
  public void testMembersOfAnUntypedParameter() {
    assertMarked(inFunction("row", "trace(row.name);"));
    assertMarked(inFunction("", "var matches = function(row) return row.name == 'a'; trace(matches);"));
  }

  @Test
  @DisplayName("a value of a constrained type parameter has the members of the constraint and no others")
  public void testMembersOfAConstrainedTypeParameter() {
    assertMarked("""
      class Foo { public function known():Void {} }
      class Main {
        static function make<T:Foo>(n:Int):T return null;
        static function f() {
          make(1).known();
          make(1).missing();
          var kept = make(1);
          kept.known();
          kept.absent();
        }
      }
      """, "missing", "absent");
  }

  @Test
  @DisplayName("a constraint that is a type parameter or a macro-built class does not settle the members")
  public void testMembersBehindAnOpenConstraint() {
    myFixture.addFileToProject("Built.hx", "@:build(Gen.run()) class Built { public function new() {} }");
    myFixture.addFileToProject("Gen.hx", "class Gen { public static macro function run():Dynamic return null; }");
    myFixture.addFileToProject("Group.hx", """
      class Foo { public function known():Void {} }
      class Group<B> { public function new() {} public function get<T:B>(n:Int):T return null; }
      """);
    myFixture.addFileToProject("Make.hx", """
      class Make {
        public static function same<K, T:K>(k:K):T return null;
        public static function built<T:Built>(n:Int):T return null;
        public static function nested<B:Group.Foo, T:B>(n:Int):T return null;
      }
      """);
    assertMarked(inFunction("", "var g = new Group<Group.Foo>(); g.get(1).known();"));
    assertMarked(inFunction("", "Make.same('a').length; var kept = Make.same('a'); kept.length;"));
    assertMarkedAs(MAY_BE_GENERATED, inFunction("", "Make.built(1).generated(); var kept = Make.built(1); kept.added();"), "generated", "added");
    assertMarked(inFunction("", "Make.nested(1).known(); Make.nested(1).missing();"), "missing");
  }

  @Test
  @DisplayName("names in untyped code are not reported")
  public void testUntypedCode() {
    assertMarked(inFunction("s:String", "trace(untyped s.nothing);"));
    assertMarked(inFunction("s:String", "untyped { trace(s.nothing); s.more(); }"));
    assertMarked(inFunction("s:String", "trace(untyped __global__.a);"));
    assertMarked("class Main { static function f(s:String) untyped { return s.nothing; } }");
  }

  @Test
  @DisplayName("a member the receiver's type lacks is reported")
  public void testMembersOfAKnownType() {
    assertMarked(inFunction("s:String", "trace(s.nothing);"), "nothing");
    assertMarked(inFunction("s:String", "trace(s.length.nothing);"), "nothing");
    assertMarked(inFunction("s:String", "trace(untyped s.first, s.second);"), "second");
    assertMarked(inFunction("d:Dynamic, s:String", "trace(d.a, s.nothing);"), "nothing");
    assertMarked("class Other {}\n" + inFunction("", "trace(Other.nothing);"), "nothing");
    assertMarked(inFunction("", "trace(missing);"), "missing");
    assertMarked(inFunction("", "trace(missing.member);"), "missing", "member");
    assertMarked(inFunction("", "missing().member();"), "missing", "member");
    assertMarked(inFunction("", "trace(haxe.Nothing);"), "Nothing");
    assertMarked(inFunction("x:haxe.Nothing", "trace(1);"), "Nothing");
  }

  @Test
  @DisplayName("a member a build macro may have added is a weak warning")
  public void testMemberOfAMacroBuiltClass() {
    String classes = """
      class Tools { public static function build() { return null; } }
      @:build(Tools.build()) class Built { public function new() {} }
      class Derived extends Built {}
      class Plain { public function new() {} }
      """;
    assertMarkedAs(MAY_BE_GENERATED, classes + inFunction("b:Built", "trace(b.added);"), "added");
    assertMarkedAs(MAY_BE_GENERATED, classes + inFunction("b:Derived", "trace(b.added);"), "added");
    assertMarkedAs(MAY_BE_GENERATED, classes + inFunction("", "trace(Built.added);"), "added");
    assertMarkedAs(MAY_BE_GENERATED, classes + inFunction("b:Built", "trace(b.added().more, b.added.more);"), "added", "added");
    assertMarked(classes + inFunction("b:Plain", "trace(b.added);"), "added");
    assertMarkedAs(MAY_BE_GENERATED, classes + "@:build(Tools.build()) " + inFunction("", "trace(added); added();"), "added", "added");
    assertMarked(classes + inFunction("", "trace(added);"), "added");
  }

  @Test
  @DisplayName("a generated member is recognized on an array element, a call and a value in parentheses")
  public void testMemberOfAMacroBuiltClassOnOtherReceivers() {
    myFixture.addFileToProject("Built.hx", "@:build(Gen.run()) class Built { public function new() {} public static function make():Built return new Built(); }");
    myFixture.addFileToProject("Gen.hx", "class Gen { public static macro function run():Dynamic return null; }");
    for (String receiver : List.of("all[0]", "[for (i in 0...3) Built.make()][0]", "Built.make()", "(one)", "maybe")) {
      assertMarkedAs(MAY_BE_GENERATED, inFunction("all:Array<Built>, one:Built, maybe:Null<Built>", receiver + ".generated();"), "generated");
    }
    assertMarked(inFunction("all:Array<Array<Int>>", "all[0].generated();"), "generated");
  }

  @Test
  @DisplayName("the macros of a test framework add nothing a test could name")
  public void testNamesInATestClass() {
    myFixture.addFileToProject("utest/ITest.hx", "package utest; @:autoBuild(utest.TestBuilder.build()) interface ITest {}");
    myFixture.addFileToProject("utest/Test.hx", "package utest; class Test implements ITest { public function new() {} }");
    assertMarked("class Main extends utest.Test { function testAdded() { trace(added); } }", "added");
  }

  @Test
  @DisplayName("a macro class declared for macros alone is found by its module")
  public void testMacroClassUnderIfMacro() {
    myFixture.addFileToProject("tools/Wire.hx", "package tools;\n#if macro\nclass Wire { public static function build() return null; }\n#end\n");
    assertMarked("@:build(tools.Wire.build()) class Main {}");
    assertMarked("@:build(tools.Gone.build()) class Main {}", "Gone", "build");
    assertMarked("@:access(tools.Wire) class Main {}", "Wire");
  }

  @Test
  @DisplayName("a build macro that its class does not declare is reported")
  public void testMisspelledBuildMacro() {
    myFixture.addFileToProject("tools/Open.hx", "package tools;\nclass Open { public static macro function build():Dynamic return null; }\n");
    myFixture.addFileToProject("tools/Half.hx", "package tools;\nclass Half {\n#if macro\npublic static function build() return null;\n#end\n}\n");
    assertMarked("@:build(tools.Open.build()) @:build(tools.Half.build()) class Main {}");
    assertMarked("@:build(tools.Open.biuld()) @:build(tools.Half.biuld()) class Main {}", "biuld", "biuld");
  }

  @Test
  @DisplayName("an abstract that answers dot access with a function has any member")
  public void testAbstractWithDotAccess() {
    String node = "abstract Node(String) { @:op(a.b) function child(name:String):Node return this; public function text():String return this; }\n";
    assertMarked(node + inFunction("n:Node", "trace(n.a.b.text());"));
    assertMarked("abstract Node(String) { @:op(a + b) function plus(o:Node):Node return this; }\n" + inFunction("n:Node", "trace(n.a);"), "a");
  }

  @Test
  @DisplayName("an argument of an unknown function may be a value of the enum it takes")
  public void testArgumentOfAnUnknownFunction() {
    assertMarked(inFunction("", "missing(1, Left);"), "missing");
    assertMarked(inFunction("", "missing(left);"), "missing", "left");
    assertMarked(inFunction("n:Int", "f(Left);"), "Left");
    assertMarked(inFunction("d:Dynamic", "d.register(Missing);"), "Missing");
    assertMarked(inFunction("row", "row.call(Missing);"), "Missing");
  }

  @Test
  @DisplayName("a file created later resolves the import that names it")
  public void testImportOfAFileCreatedLater() {
    myFixture.addFileToProject("app/Other.hx", "package app; class Other {}");
    PsiFile user = myFixture.addFileToProject("app/User.hx", "package app;\nimport app.Late;\nclass User { var late:Late; var other:Other; }");
    myFixture.openFileInEditor(user.getVirtualFile());
    assertEquals(List.of("Late", "Late"), unresolvedNames());
    myFixture.addFileToProject("app/Late.hx", "package app; class Late {}");
    assertEquals(List.of(), unresolvedNames());
  }

  private List<String> unresolvedNames() {
    return myFixture.doHighlighting().stream()
      .filter(info -> info.getDescription() != null && info.getDescription().startsWith("Unresolved"))
      .map(HighlightInfo::getText)
      .toList();
  }

  @Test
  @DisplayName("a member declared Dynamic in a macro-built class may take an enum's values")
  public void testArgumentOfAMemberTypedByAMacro() {
    myFixture.addFileToProject("Signal.hx", "@:genericBuild(SignalMacro.build()) class Signal<T> { public var dispatch:Dynamic; public function add(n:Int):Void {} }");
    myFixture.addFileToProject("Open.hx", "class Open { public var dispatch:Dynamic; }");
    assertMarked(inFunction("s:Signal<Int->Void>", "s.dispatch(1, Left);"));
    assertMarked(inFunction("s:Signal<Int->Void>", "s.dispatch(1, left); s.add(Left);"), "left", "Left");
    assertMarked(inFunction("s:Open", "s.dispatch(1, Left);"), "Left");
  }

  @Test
  @DisplayName("a group reference in a replacement string is no name")
  public void testGroupReferenceInAString() {
    assertMarked(inFunction("s:String", "trace(~/a(b)/.replace(s, '$1 $s'));"));
    assertMarked(inFunction("s:String", "trace('$missing');"), "missing");
  }

  @Test
  @DisplayName("a comparison finds the values of the left side's enum")
  public void testEnumValueInAComparison() {
    String kind = "class Kinds { public static function of(v:Int):Kind return null; }\n";
    myFixture.addFileToProject("Kind.hx", "enum Kind { KA; KB(v:Int); }");
    assertMarked(kind + inFunction("v:Int", "trace(Kinds.of(v) == KA);"));
    assertMarked(kind + inFunction("v:Int", "trace(Kinds.of(v) != KA);"));
    assertMarked(kind + inFunction("k:Kind", "trace(k == KA);"));
    assertMarked(kind + inFunction("", "var k = Kinds.of(1); trace(k == KA);"));
    assertMarked(kind + inFunction("v:Int", "trace(Kinds.of(v) == KC);"), "KC");
  }

  @Test
  @DisplayName("the std prefix names the root package")
  public void testStdPrefix() {
    assertMarked(inFunction("names:std.Array<std.String>", "trace(names.length); trace(std.Std.string(1));"));
    assertMarked(inFunction("", "trace(std);"), "std");
    assertMarked(inFunction("x:std.Nothing", "trace(1);"), "Nothing");
  }

  @Test
  @DisplayName("an import that finds nothing keeps its name from meaning another class")
  public void testNameOfAnUnresolvedImport() {
    myFixture.addFileToProject("Assert.hx", "class Assert { public static function equals(a:Int, b:Int, message:String):Void {} }");
    String call = inFunction("", "Assert.equals(1, 2);");
    assertMarked("import missing.Assert;\n" + call, "missing", "Assert", "Assert");
    assertMarked("import missing.Other as Assert;\n" + call, "missing", "Other");
    assertMarked(call.replace("1, 2", "1, 2, ''"));
  }

  @Test
  @DisplayName("a variable can use the ones declared before it in the same statement")
  public void testVariablesOfOneStatement() {
    assertMarked(inFunction("", "var a = 1.0, b = a, c = a + b; trace(c);"));
    assertMarked(inFunction("w:Float", "for (i in 0...3) { var inset = 4.0, right = w - inset - 6; trace(right); }"));
    assertMarked(inFunction("", "var a = b, b = 1; trace(a);"), "b");
    assertMarked(inFunction("", "var a = a; trace(a);"), "a");
  }

  @Test
  @DisplayName("an argument types the parameter of a lambda through Iterable and other structures")
  public void testLambdaParameterTypedThroughAStructure() {
    String rows = "rows:Array<{name:String}>";
    assertMarked(inFunction(rows, "Lambda.find(rows, x -> x.name == '').name;"));
    assertMarked(inFunction(rows, "Lambda.exists(rows, x -> x.nope == '');"), "nope");
    assertMarked(inFunction(rows, "Lambda.count(rows, function(x) return x.nope == '');"), "nope");
    assertMarked(inFunction("rows:Map<String, {name:String}>", "Lambda.find(rows, x -> x.name == '' || x.nope);"), "nope");
    assertMarked("using Lambda;\n" + inFunction(rows, "rows.find(x -> x.name == '' || x.nope);"), "nope");
    assertMarked(inFunction("rows:List<{name:String}>", "Lambda.find(rows, x -> x.name == '' || x.nope);"), "nope");

    String take = "class Take { public static function box<T>(it:Box<T>, f:T->Dynamic):Void {} public static function node<T>(it:Node<T>, f:T->Dynamic):Void {} }\n"
                  + "typedef Box<T> = {value:T};\ntypedef Node<T> = {value:T, next:Node<T>};\n";
    assertMarked(take + inFunction("b:{value:String}", "Take.box(b, x -> x.length); Take.box(b, x -> x.nope);"), "nope");
    assertMarked(take + inFunction("", "Take.box({value: 'a'}, x -> x.length); Take.box({value: 1}, x -> x.nope);"), "nope");
    assertMarked(take + inFunction("c:{value:String, next:Node<String>}", "Take.node(c, x -> x.length); Take.node(c, x -> x.nope);"), "nope");
  }

  @Test
  @DisplayName("the function type of a field types the lambda assigned to it")
  public void testParameterOfAnAssignedLambda() {
    String main = "class Main { var on:{name:String}->Int->Void; function f() { %s } }";
    assertMarked(main.formatted("on = (row, i) -> trace(row.name); on = (row, i) -> trace(row.nope);"), "nope");
    String single = "class Main { var on:{name:String}->Void; function f() { %s } }";
    assertMarked(single.formatted("on = row -> trace(row.name); on = row -> trace(row.nope);"), "nope");
  }

  @Test
  @DisplayName("the expected type offers the values of its enum, also inside Null")
  public void testEnumValueFromTheExpectedType() {
    myFixture.addFileToProject("mode/Plain.hx", "package mode;\nenum Plain { Low; Mid; High; }");
    myFixture.addFileToProject("mode/Level.hx", "package mode;\nenum abstract Level(Int) { var Low = 0; var Mid = 1; var High = 2; }");
    for (String type : List.of("mode.Plain", "mode.Level")) {
      String body = "class Main { static function f(y:Float, level:Null<" + type + ">):Null<" + type + "> { %s } }";
      assertMarked(body.formatted("return High;"));
      assertMarked(body.formatted("return y < 1 ? Low : y < 2 ? null : y < 3 ? Mid : High;"));
      assertMarked(body.formatted("return if (y < 1) Low else High;"));
      assertMarked(body.formatted("trace(level ?? Mid); if (level == Low || level != High) return null; return level;"));
      assertMarked(body.formatted("trace(level ?? None); if (level == None) return null; return None;"), "None", "None", "None");
    }
  }

  @Test
  @DisplayName("rest arguments are a haxe.Rest")
  public void testRestArguments() {
    assertMarked(inFunction("...s:Int", "trace(s.toArray(), s.length, s.append(1), s[0]); for (x in s) trace(x);"));
    assertMarked(inFunction("...s:Int", "trace(s.join(','));"), "join");
  }

  @Test
  @DisplayName("an abstract that forwards everything to a Dynamic has any member")
  public void testAbstractOverDynamic() {
    assertMarked("@:forward abstract Open(Dynamic) {}\n" + inFunction("o:Open", "trace(o.a.b); o.c = 1;"));
    assertMarked("typedef Any2 = Dynamic;\n@:forward abstract Open(Any2) {}\n" + inFunction("o:Open", "trace(o.a);"));
    assertMarked("abstract Closed(Dynamic) {}\n" + inFunction("o:Closed", "trace(o.a);"), "a");
    assertMarked("@:forward abstract Text(String) {}\n" + inFunction("o:Text", "trace(o.length, o.a);"), "a");
  }

  @Test
  @DisplayName("only metadata that names declarations has its arguments looked up")
  public void testMetadataArguments() {
    assertMarked("@:dox(hide) @:meta(name) @:custom(foo.bar, baz) class Main {}");
    assertMarked("@:access(missing.Other) class Main {}", "missing", "Other");
    assertMarked("@:build(Missing.build()) class Main {}", "Missing", "build");
  }

  private static String inFunction(String parameters, String body) {
    return "class Main {\n  static function f(" + parameters + ") {\n    " + body + "\n  }\n}\n";
  }

  private void assertMarked(String source, String... names) {
    assertMarkedAs(UNRESOLVED, source, names);
  }

  private void assertMarkedAs(String message, String source, String... names) {
    myFixture.configureByText("Main.hx", source);
    List<String> expected = new ArrayList<>();
    for (String name : names) expected.add(name + ": " + message);
    List<String> marked = new ArrayList<>();
    for (HighlightInfo info : myFixture.doHighlighting()) {
      String description = info.getDescription();
      if (description != null && description.startsWith(UNRESOLVED)) marked.add(info.getText() + ": " + description);
    }
    assertEquals(expected, marked, source);
  }
}
