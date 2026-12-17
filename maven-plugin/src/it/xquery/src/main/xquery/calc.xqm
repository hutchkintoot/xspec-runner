module namespace calc = "urn:it:calc";

declare function calc:add($a as xs:integer, $b as xs:integer) as xs:integer {
  $a + $b
};

declare function calc:double($n as xs:integer) as xs:integer {
  trace($n * 2, 'calc:double')
};
