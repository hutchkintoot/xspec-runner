module namespace str = "urn:it:strings";

declare function str:shout($s as xs:string) as xs:string {
  upper-case($s) || '!'
};
